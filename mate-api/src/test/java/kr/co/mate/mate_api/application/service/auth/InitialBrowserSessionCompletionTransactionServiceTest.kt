package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord
import kr.co.mate.mate_api.application.port.out.auth.result.IssuedAccessToken
import kr.co.mate.mate_api.application.port.out.auth.result.ParsedRefreshToken
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class InitialBrowserSessionCompletionTransactionServiceTest {
    private val accounts = mock(AccountPort::class.java)
    private val sessions = mock(AccountLoginSessionPort::class.java)
    private val secrets = mock(AuthenticationSecretPort::class.java)
    private val accessTokens = mock(AccessTokenIssuerPort::class.java)
    private val memberships = mock(CompanyMembershipPort::class.java)
    private val service =
        InitialBrowserSessionCompletionTransactionService(
            accounts,
            sessions,
            secrets,
            accessTokens,
            memberships,
            AuthenticationProperties(),
            Clock.fixed(Instant.parse("2026-08-24T03:00:00Z"), ZoneOffset.UTC),
        )

    @BeforeEach
    fun setUp() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(sessions.findByIdForUpdate(SESSION_ID)).thenReturn(session())
        `when`(secrets.matchesRefreshTokenDigest(SUBMITTED_DIGEST, STORED_DIGEST)).thenReturn(true)
        `when`(accessTokens.issue(AccessTokenIssueCommand(ACCOUNT_ID, SESSION_ID, NOW)))
            .thenReturn(IssuedAccessToken(ACCESS_TOKEN, NOW.plusMinutes(30)))
    }

    @Test
    fun `same initial credential completes repeatedly without rotating or updating session`() {
        val first = service.complete(prepared())
        val retry = service.complete(prepared())

        assertThat(first.loginSessionId).isEqualTo(SESSION_ID)
        assertThat(first.refreshToken.value).isEqualTo(RAW_TOKEN)
        assertThat(retry.loginSessionId).isEqualTo(SESSION_ID)
        assertThat(retry.refreshToken.value).isEqualTo(RAW_TOKEN)
        inOrder(accounts, sessions).apply {
            verify(accounts).findByIdForUpdate(ACCOUNT_ID)
            verify(sessions).findByIdForUpdate(SESSION_ID)
            verify(accounts).findByIdForUpdate(ACCOUNT_ID)
            verify(sessions).findByIdForUpdate(SESSION_ID)
        }
        verify(sessions, never()).update(anySessionUpdate())
    }

    @Test
    fun `initial completion calculates company role from stored permissions`() {
        `when`(memberships.findActiveByAccountId(ACCOUNT_ID)).thenReturn(membership(CompanyPermissionPreset.VIEWER))

        val result = service.complete(prepared())

        assertThat(result.companyMembership?.role).isEqualTo(CompanyRole.VIEWER)
    }

    @Test
    fun `mismatched completion credential fails without revoking active session`() {
        `when`(secrets.matchesRefreshTokenDigest(SUBMITTED_DIGEST, STORED_DIGEST)).thenReturn(false)

        assertError(AuthenticationErrorCode.SESSION_INVALID) { service.complete(prepared()) }

        verify(sessions, never()).update(anySessionUpdate())
        verifyNoInteractions(accessTokens, memberships)
    }

    @Test
    fun `expired completion credential fails without rotating digest`() {
        `when`(sessions.findByIdForUpdate(SESSION_ID)).thenReturn(session(createdAt = NOW.minusMinutes(5)))

        assertError(AuthenticationErrorCode.SESSION_INVALID) { service.complete(prepared()) }

        verify(sessions, never()).update(anySessionUpdate())
        verifyNoInteractions(accessTokens, memberships)
    }

    @Test
    fun `inactive account fails without changing session`() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account(AccountStatus.SUSPENDED))

        assertError(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE) { service.complete(prepared()) }

        verify(sessions, never()).update(anySessionUpdate())
        verifyNoInteractions(accessTokens, memberships)
    }

    private fun prepared() =
        PreparedInitialBrowserSessionCompletion(
            ACCOUNT_ID,
            ParsedRefreshToken(SESSION_ID, SUBMITTED_DIGEST),
            BrowserRefreshToken(SESSION_ID, RAW_TOKEN),
        )

    private fun account(status: AccountStatus = AccountStatus.ACTIVE) =
        AccountRecord(
            ACCOUNT_ID,
            Email.of("user@example.com"),
            "사용자",
            null,
            null,
            NOW.minusDays(1),
            false,
            status,
            NOW.minusDays(1),
            NOW.minusDays(1),
            null,
        )

    private fun membership(preset: CompanyPermissionPreset) =
        CompanyMembershipRecord(
            1L,
            ACCOUNT_ID,
            7L,
            2L,
            "사원",
            CompanyPositionType.CUSTOM,
            CompanyPermissionPresetRegistry.permissionsFor(preset),
            1L,
            CompanyMembershipStatus.ACTIVE,
            NOW,
            null,
            null,
            NOW,
            NOW,
        )

    private fun session(
        refreshExpiresAt: OffsetDateTime = NOW.plusDays(7),
        createdAt: OffsetDateTime = NOW,
    ) = AccountLoginSessionRecord(
        SESSION_ID,
        ACCOUNT_ID,
        AuthClientType.WEB,
        STORED_DIGEST,
        refreshExpiresAt,
        NOW,
        null,
        null,
        null,
        createdAt,
        createdAt,
    )

    private fun assertError(
        expected: AuthenticationErrorCode,
        block: () -> Unit,
    ) {
        val exception = assertThrows<MateException>(block)
        assertThat(exception.errorCode).isEqualTo(expected)
    }

    private fun anySessionUpdate(): AccountLoginSessionUpdateCommand {
        org.mockito.ArgumentMatchers.any<AccountLoginSessionUpdateCommand>()
        return AccountLoginSessionUpdateCommand(SESSION_ID, null, NOW, null, null, null, NOW)
    }

    private companion object {
        const val ACCOUNT_ID = 7L
        const val STORED_DIGEST = "stored-digest"
        const val SUBMITTED_DIGEST = "submitted-digest"
        const val ACCESS_TOKEN = "signed.access.jwt"
        const val RAW_TOKEN =
            "00000000-0000-0000-0000-000000000149.RRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRR"
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
    }
}
