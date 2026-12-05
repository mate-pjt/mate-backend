package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionCommand
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.util.UUID

class InitialBrowserSessionCompletionServiceTest {
    private val secrets = mock(AuthenticationSecretPort::class.java)
    private val oauthSecrets = mock(OAuthSecretPort::class.java)
    private val transactions = mock(InitialBrowserSessionCompletionTransactionService::class.java)
    private val audits = mock(AuthenticationAuditPort::class.java)
    private val service = InitialBrowserSessionCompletionService(secrets, oauthSecrets, transactions, audits)

    @Test
    fun `missing binding fails before generating token or opening transaction`() {
        val error = assertThrows<MateException> { service.complete(InitialBrowserSessionCompletionCommand(FLOW_ID, null, ORIGIN)) }
        assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.SESSION_INVALID)
        verifyNoInteractions(secrets, oauthSecrets, transactions, audits)
    }

    @Test
    fun `binding digest and fresh token reach transaction and audit follows success`() {
        val result = mock(LoginResult::class.java)
        `when`(result.accountId).thenReturn(7L)
        `when`(result.loginSessionId).thenReturn(SESSION_ID)
        `when`(oauthSecrets.digestBrowserBinding(BINDING)).thenReturn("binding-digest")
        `when`(secrets.generateRefreshToken(anyUuid())).thenReturn(TOKEN)
        `when`(transactions.complete(anyPrepared())).thenReturn(InitialBrowserSessionCompletionOutcome(result, PREVIOUS_ID))

        assertThat(service.complete(InitialBrowserSessionCompletionCommand(FLOW_ID, BINDING, ORIGIN))).isSameAs(result)
        val submitted =
            mockingDetails(transactions)
                .invocations
                .single { it.method.name == "complete" }
                .getArgument<PreparedInitialBrowserSessionCompletion>(0)
        assertThat(submitted.flowId).isEqualTo(FLOW_ID)
        assertThat(submitted.requestOrigin).isEqualTo(ORIGIN)
        assertThat(submitted.browserBindingDigest).isEqualTo("binding-digest")
        assertThat(submitted.refreshToken).isSameAs(TOKEN)
        inOrder(transactions, audits).apply {
            verify(transactions).complete(submitted)
            verify(audits).record(AuthenticationAuditEvent.LoginSucceeded(7L, SESSION_ID))
            verify(audits).record(AuthenticationAuditEvent.WebSessionReplaced(7L, PREVIOUS_ID, SESSION_ID))
        }
        assertThat(submitted.toString()).doesNotContain(TOKEN.value, TOKEN.digest, "binding-digest")
    }

    @Test
    fun `failed completion does not record successful login`() {
        `when`(oauthSecrets.digestBrowserBinding(BINDING)).thenReturn("binding-digest")
        `when`(secrets.generateRefreshToken(anyUuid())).thenReturn(TOKEN)
        `when`(transactions.complete(anyPrepared())).thenThrow(MateException(AuthenticationErrorCode.SESSION_INVALID))
        assertThrows<MateException> { service.complete(InitialBrowserSessionCompletionCommand(FLOW_ID, BINDING, ORIGIN)) }
        verifyNoInteractions(audits)
    }

    @Test
    fun `네이버가 꺼진 서버는 시도를 찾기 전에 미설정 오류를 낸다`() {
        val error =
            assertThrows<MateException> {
                service.complete(InitialBrowserSessionCompletionCommand(FLOW_ID, BINDING, ORIGIN, SocialAuthProvider.NAVER))
            }
        assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_PROVIDER_NOT_CONFIGURED)
        verifyNoInteractions(secrets, oauthSecrets, transactions, audits)
    }

    private fun anyUuid(): UUID {
        any<UUID>()
        return SESSION_ID
    }

    private fun anyPrepared(): PreparedInitialBrowserSessionCompletion {
        any<PreparedInitialBrowserSessionCompletion>()
        return PreparedInitialBrowserSessionCompletion(FLOW_ID, ORIGIN, "digest", TOKEN)
    }

    private companion object {
        const val ORIGIN = "https://mate.example"
        val FLOW_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000234")
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val PREVIOUS_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000148")
        val BINDING = "B".repeat(43)
        val TOKEN = GeneratedRefreshToken(SESSION_ID, "$SESSION_ID.${"R".repeat(43)}", "refresh-digest")
    }
}
