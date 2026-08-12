package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountAuthenticationStateRecord
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenVerifierPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenVerifyCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord
import kr.co.mate.mate_api.application.port.out.auth.result.VerifiedAccessTokenClaims
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

class AccessAuthenticationServiceTest {
    private lateinit var verifierPort: AccessTokenVerifierPort
    private lateinit var accountPort: AccountPort
    private lateinit var sessionPort: AccountLoginSessionPort
    private lateinit var clock: CountingClock
    private lateinit var service: AccessAuthenticationService

    @BeforeEach
    fun setUp() {
        verifierPort = mock(AccessTokenVerifierPort::class.java)
        accountPort = mock(AccountPort::class.java)
        sessionPort = mock(AccountLoginSessionPort::class.java)
        clock = CountingClock(NOW.toInstant())
        service = AccessAuthenticationService(verifierPort, accountPort, sessionPort, clock)
        `when`(verifierPort.verify(anyVerifyCommand())).thenReturn(CLAIMS)
    }

    @Test
    fun `valid JWT session and active account produce minimal principal with one clock read`() {
        `when`(sessionPort.findById(SESSION_ID)).thenReturn(session())
        `when`(accountPort.findAuthenticationStateById(ACCOUNT_ID))
            .thenReturn(AccountAuthenticationStateRecord(ACCOUNT_ID, AccountStatus.ACTIVE))

        val principal = service.authenticate(AccessAuthenticationCommand(ACCESS_TOKEN))

        assertThat(principal.accountId).isEqualTo(ACCOUNT_ID)
        assertThat(principal.loginSessionId).isEqualTo(SESSION_ID)
        assertThat(principal.toString()).doesNotContain(ACCESS_TOKEN)
        assertThat(clock.instantCalls).isEqualTo(1)
        val commandCaptor = ArgumentCaptor.forClass(AccessTokenVerifyCommand::class.java)
        verify(verifierPort).verify(captureVerifyCommand(commandCaptor))
        assertThat(commandCaptor.value.accessToken).isEqualTo(ACCESS_TOKEN)
        assertThat(commandCaptor.value.verifiedAt).isEqualTo(NOW)
    }

    @Test
    fun `replaced session has its dedicated authentication error`() {
        `when`(sessionPort.findById(SESSION_ID))
            .thenReturn(
                session(
                    digest = null,
                    revokedAt = NOW.minusMinutes(1),
                    reason = AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN,
                    replacementId = UUID.randomUUID(),
                ),
            )

        assertError(AuthenticationErrorCode.SESSION_REPLACED)
        verifyNoInteractions(accountPort)
    }

    @Test
    fun `replaced session belonging to another account remains a generic invalid session`() {
        `when`(sessionPort.findById(SESSION_ID))
            .thenReturn(
                session(
                    accountId = 99L,
                    digest = null,
                    revokedAt = NOW.minusMinutes(1),
                    reason = AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN,
                    replacementId = UUID.randomUUID(),
                ),
            )

        assertError(AuthenticationErrorCode.SESSION_INVALID)
        verifyNoInteractions(accountPort)
    }

    @Test
    fun `missing mismatched revoked expired or credentialless session is invalid`() {
        val invalidSessions =
            listOf<AccountLoginSessionRecord?>(
                null,
                session(accountId = 99L),
                session(digest = null),
                session(digest = null, revokedAt = NOW.minusMinutes(1), reason = AccountLoginSessionRevokeReason.USER_LOGOUT),
                session(expiresAt = NOW),
            )

        invalidSessions.forEach { candidate ->
            `when`(sessionPort.findById(SESSION_ID)).thenReturn(candidate)
            assertError(AuthenticationErrorCode.SESSION_INVALID)
        }
        verifyNoInteractions(accountPort)
    }

    @Test
    fun `missing deleted mismatched or inactive account is forbidden after valid session`() {
        `when`(sessionPort.findById(SESSION_ID)).thenReturn(session())
        val invalidAccounts =
            listOf(
                null,
                AccountAuthenticationStateRecord(99L, AccountStatus.ACTIVE),
                AccountAuthenticationStateRecord(ACCOUNT_ID, AccountStatus.SUSPENDED),
                AccountAuthenticationStateRecord(ACCOUNT_ID, AccountStatus.WITHDRAWN),
            )

        invalidAccounts.forEach { account ->
            `when`(accountPort.findAuthenticationStateById(ACCOUNT_ID)).thenReturn(account)
            assertError(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
        }
    }

    @Test
    fun `unexpected persistence failure is not converted to an authentication error`() {
        val failure = IllegalStateException("database unavailable")
        `when`(sessionPort.findById(SESSION_ID)).thenThrow(failure)

        assertThatThrownBy { service.authenticate(AccessAuthenticationCommand(ACCESS_TOKEN)) }
            .isSameAs(failure)
    }

    private fun assertError(expected: AuthenticationErrorCode) {
        assertThatThrownBy { service.authenticate(AccessAuthenticationCommand(ACCESS_TOKEN)) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(expected) }
    }

    private fun session(
        accountId: Long = ACCOUNT_ID,
        clientType: AuthClientType = AuthClientType.WEB,
        digest: String? = "refresh-digest",
        expiresAt: OffsetDateTime = NOW.plusDays(1),
        revokedAt: OffsetDateTime? = null,
        reason: AccountLoginSessionRevokeReason? = null,
        replacementId: UUID? = null,
    ) = AccountLoginSessionRecord(
        id = SESSION_ID,
        accountId = accountId,
        clientType = clientType,
        refreshTokenDigest = digest,
        refreshExpiresAt = expiresAt,
        lastRefreshedAt = NOW.minusDays(1),
        revokedAt = revokedAt,
        revokeReason = reason,
        replacedBySessionId = replacementId,
        createdAt = NOW.minusDays(1),
        updatedAt = NOW.minusDays(1),
    )

    private class CountingClock(
        private val fixedInstant: Instant,
    ) : Clock() {
        var instantCalls: Int = 0
            private set

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this

        override fun instant(): Instant {
            instantCalls += 1
            return fixedInstant
        }
    }

    private fun anyVerifyCommand(): AccessTokenVerifyCommand {
        any<AccessTokenVerifyCommand>()
        return AccessTokenVerifyCommand("placeholder", NOW)
    }

    private fun captureVerifyCommand(captor: ArgumentCaptor<AccessTokenVerifyCommand>): AccessTokenVerifyCommand {
        captor.capture()
        return AccessTokenVerifyCommand("placeholder", NOW)
    }

    private companion object {
        const val ACCESS_TOKEN = "header.payload.signature"
        const val ACCOUNT_ID = 42L
        val SESSION_ID: UUID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000042")
        val TOKEN_ID: UUID = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000043")
        val NOW: OffsetDateTime = OffsetDateTime.of(2026, 8, 11, 5, 45, 0, 0, ZoneOffset.UTC)
        val CLAIMS = VerifiedAccessTokenClaims(ACCOUNT_ID, SESSION_ID, TOKEN_ID)
    }
}
