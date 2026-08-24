package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionCommand
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord
import kr.co.mate.mate_api.application.port.out.auth.result.ParsedRefreshToken
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime
import java.util.UUID

class InitialBrowserSessionCompletionServiceTest {
    private val secrets = mock(AuthenticationSecretPort::class.java)
    private val sessions = mock(AccountLoginSessionPort::class.java)
    private val transactions = mock(InitialBrowserSessionCompletionTransactionService::class.java)
    private val service = InitialBrowserSessionCompletionService(secrets, sessions, transactions)

    @Test
    fun `missing or malformed completion credential is rejected before database transaction`() {
        `when`(secrets.parseRefreshToken("malformed")).thenReturn(null)

        listOf(null, "malformed").forEach { token ->
            val exception = assertThrows<MateException> { service.complete(InitialBrowserSessionCompletionCommand(token)) }
            assertThat(exception.errorCode).isEqualTo(AuthenticationErrorCode.SESSION_INVALID)
        }
        verifyNoInteractions(sessions, transactions)
    }

    @Test
    fun `valid completion credential delegates the preview account and unchanged credential to the transaction`() {
        val parsed = ParsedRefreshToken(SESSION_ID, "submitted-digest")
        val preview = sessionRecord()
        val expected = mock(LoginResult::class.java)
        `when`(secrets.parseRefreshToken(RAW_TOKEN)).thenReturn(parsed)
        `when`(sessions.findById(SESSION_ID)).thenReturn(preview)
        `when`(transactions.complete(anyPrepared())).thenReturn(expected)

        val result = service.complete(InitialBrowserSessionCompletionCommand(RAW_TOKEN))

        assertThat(result).isSameAs(expected)
        val prepared = capturePrepared()
        assertThat(prepared.accountId).isEqualTo(7L)
        assertThat(prepared.submitted).isSameAs(parsed)
        assertThat(prepared.credential.sessionId).isEqualTo(SESSION_ID)
        assertThat(prepared.credential.value).isEqualTo(RAW_TOKEN)
    }

    @Test
    fun `well formed credential without a persisted session is rejected before the transaction`() {
        `when`(secrets.parseRefreshToken(RAW_TOKEN)).thenReturn(ParsedRefreshToken(SESSION_ID, "submitted-digest"))
        `when`(sessions.findById(SESSION_ID)).thenReturn(null)

        val error = assertThrows<MateException> { service.complete(InitialBrowserSessionCompletionCommand(RAW_TOKEN)) }

        assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.SESSION_INVALID)
        verifyNoInteractions(transactions)
    }

    private fun sessionRecord() =
        AccountLoginSessionRecord(
            SESSION_ID,
            7L,
            AuthClientType.WEB,
            "stored-digest",
            NOW.plusDays(7),
            NOW,
            null,
            null,
            null,
            NOW,
            NOW,
        )

    private fun anyPrepared(): PreparedInitialBrowserSessionCompletion {
        org.mockito.ArgumentMatchers.any<PreparedInitialBrowserSessionCompletion>()
        return PreparedInitialBrowserSessionCompletion(
            7L,
            ParsedRefreshToken(SESSION_ID, "fallback"),
            BrowserRefreshToken(SESSION_ID, RAW_TOKEN),
        )
    }

    private fun capturePrepared(): PreparedInitialBrowserSessionCompletion {
        val invocation =
            org.mockito.Mockito
                .mockingDetails(transactions)
                .invocations
                .single { it.method.name == "complete" }
        return invocation.getArgument(0)
    }

    private companion object {
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
        const val RAW_TOKEN = "00000000-0000-0000-0000-000000000149.RRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRR"
    }
}
