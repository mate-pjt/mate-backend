package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.LogoutCommand
import kr.co.mate.mate_api.application.port.input.auth.RefreshCommand
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.ParsedRefreshToken
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime
import java.util.UUID

class BrowserSessionServiceTest {
    private val secrets = mock(AuthenticationSecretPort::class.java)
    private val sessions = mock(AccountLoginSessionPort::class.java)
    private val transactions = mock(BrowserSessionTransactionService::class.java)
    private val audit = mock(AuthenticationAuditPort::class.java)
    private val service = BrowserSessionService(secrets, sessions, transactions, audit)

    @BeforeEach
    fun setUp() {
        `when`(secrets.parseRefreshToken(RAW_TOKEN)).thenReturn(SUBMITTED)
    }

    @Test
    fun `missing or malformed refresh token fails before session lookup`() {
        assertError(AuthenticationErrorCode.SESSION_INVALID) { service.refresh(RefreshCommand(null)) }
        `when`(secrets.parseRefreshToken("malformed")).thenReturn(null)
        assertError(AuthenticationErrorCode.SESSION_INVALID) { service.refresh(RefreshCommand("malformed")) }

        verifyNoInteractions(sessions, transactions)
    }

    @Test
    fun `refresh prepares replacement outside transaction and maps transaction outcomes`() {
        `when`(sessions.findById(SESSION_ID)).thenReturn(session())
        `when`(secrets.generateRefreshToken(SESSION_ID)).thenReturn(REPLACEMENT)
        `when`(transactions.refresh(anyPreparedRefresh())).thenReturn(BrowserRefreshOutcome.SessionReplaced)

        assertError(AuthenticationErrorCode.SESSION_REPLACED) { service.refresh(RefreshCommand(RAW_TOKEN)) }

        verify(sessions).findById(SESSION_ID)
        verify(secrets).generateRefreshToken(SESSION_ID)
        assertThat(RefreshCommand(RAW_TOKEN).toString()).doesNotContain(RAW_TOKEN)
    }

    @Test
    fun `logout missing malformed and unknown session are idempotent without transaction`() {
        service.logout(LogoutCommand(null))
        `when`(secrets.parseRefreshToken("malformed")).thenReturn(null)
        service.logout(LogoutCommand("malformed"))
        service.logout(LogoutCommand(RAW_TOKEN))

        verify(transactions, never()).logout(anyPreparedLogout())
        verifyNoInteractions(audit)
        assertThat(LogoutCommand(RAW_TOKEN).toString()).doesNotContain(RAW_TOKEN)
    }

    @Test
    fun `committed refresh mismatch records safe event and returns public session invalid`() {
        `when`(sessions.findById(SESSION_ID)).thenReturn(session())
        `when`(secrets.generateRefreshToken(SESSION_ID)).thenReturn(REPLACEMENT)
        `when`(transactions.refresh(anyPreparedRefresh())).thenReturn(BrowserRefreshOutcome.RefreshTokenMismatch)

        assertError(AuthenticationErrorCode.SESSION_INVALID) { service.refresh(RefreshCommand(RAW_TOKEN)) }

        verify(audit).record(AuthenticationAuditEvent.RefreshTokenMismatch(ACCOUNT_ID, SESSION_ID))
    }

    @Test
    fun `logout completed event is recorded only when USER_LOGOUT transition committed`() {
        `when`(sessions.findById(SESSION_ID)).thenReturn(session())
        `when`(transactions.logout(anyPreparedLogout())).thenReturn(true)

        service.logout(LogoutCommand(RAW_TOKEN))

        verify(audit).record(AuthenticationAuditEvent.LogoutCompleted(ACCOUNT_ID, SESSION_ID))
    }

    @Test
    fun `forged logout cookie does not record completed event`() {
        `when`(sessions.findById(SESSION_ID)).thenReturn(session())
        `when`(transactions.logout(anyPreparedLogout())).thenReturn(false)

        service.logout(LogoutCommand(RAW_TOKEN))

        verifyNoInteractions(audit)
    }

    private fun assertError(
        expected: AuthenticationErrorCode,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(expected) }
            .hasMessageNotContaining(RAW_TOKEN)
            .hasMessageNotContaining(SUBMITTED.digest)
    }

    private fun session(): AccountLoginSessionRecord =
        AccountLoginSessionRecord(
            id = SESSION_ID,
            accountId = ACCOUNT_ID,
            clientType = AuthClientType.WEB,
            refreshTokenDigest = "stored-digest",
            refreshExpiresAt = NOW.plusDays(7),
            lastRefreshedAt = NOW,
            revokedAt = null,
            revokeReason = null,
            replacedBySessionId = null,
            createdAt = NOW,
            updatedAt = NOW,
        )

    private fun anyPreparedRefresh(): PreparedRefresh {
        org.mockito.ArgumentMatchers.any<PreparedRefresh>()
        return PreparedRefresh(ACCOUNT_ID, SUBMITTED, REPLACEMENT)
    }

    private fun anyPreparedLogout(): PreparedLogout {
        org.mockito.ArgumentMatchers.any<PreparedLogout>()
        return PreparedLogout(ACCOUNT_ID, SUBMITTED)
    }

    private companion object {
        const val ACCOUNT_ID = 7L
        const val RAW_TOKEN = "00000000-0000-0000-0000-000000000001.AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-10T00:00:00Z")
        val SUBMITTED = ParsedRefreshToken(SESSION_ID, "submitted-digest")
        val REPLACEMENT = GeneratedRefreshToken(SESSION_ID, RAW_TOKEN.replace('A', 'B'), "replacement-digest")
    }
}
