package kr.co.mate.mate_api.application.service.adminauth

import kr.co.mate.mate_api.application.port.input.adminauth.AdminLoginResult
import kr.co.mate.mate_api.application.port.input.adminauth.AdminLoginSession
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleCodeExchangeCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.application.service.auth.oauth.ClaimedOAuthAuthorization
import kr.co.mate.mate_api.application.service.auth.oauth.InternalReturnToPolicy
import kr.co.mate.mate_api.application.service.auth.oauth.OAuthAuthorizationTransactionService
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationPurpose
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.AdminAuthProperties
import kr.co.mate.mate_api.global.config.properties.GoogleOAuthProperties
import kr.co.mate.mate_api.global.exception.AdminAuthErrorCode
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.net.URI
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class AdminLoginServiceTest {
    private val google = mock(GoogleOAuthPort::class.java)
    private val secrets = mock(OAuthSecretPort::class.java)
    private val authorizations = mock(OAuthAuthorizationTransactionService::class.java)
    private val completion = mock(AdminLoginCompletionService::class.java)
    private val clock = Clock.fixed(Instant.parse("2026-12-05T00:00:00Z"), ZoneOffset.UTC)
    private val transactionId = UUID.randomUUID()
    private val callback = URI("http://localhost:5173/api/v1/admin/auth/google/callback")

    @Test
    fun `관리자 콜백 주소가 없으면 시작과 콜백 모두 LOGIN_NOT_CONFIGURED다`() {
        val service = service(AdminAuthProperties())

        assertThat(assertThrows<MateException> { service.start("/") }.errorCode).isEqualTo(AdminAuthErrorCode.LOGIN_NOT_CONFIGURED)
        assertThat(assertThrows<MateException> { service.complete(command()) }.errorCode)
            .isEqualTo(AdminAuthErrorCode.LOGIN_NOT_CONFIGURED)
    }

    @Test
    fun `Google이 거부하면 시도를 실패로 끝내고 OAUTH_AUTHORIZATION_DECLINED다`() {
        claimed()

        val result = service().complete(command(error = "access_denied"))

        assertThat((result as AdminLoginResult.Failed).errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_AUTHORIZATION_DECLINED)
        verify(authorizations).fail(transactionId)
    }

    @Test
    fun `확인되지 않은 이메일은 SOCIAL_SIGNUP_VERIFIED_EMAIL_REQUIRED다`() {
        claimed()
        exchangeReturns(null)

        val result = service().complete(command())

        assertThat((result as AdminLoginResult.Failed).errorCode).isEqualTo(AuthenticationErrorCode.SOCIAL_SIGNUP_VERIFIED_EMAIL_REQUIRED)
        verify(authorizations).fail(transactionId)
        verifyNoInteractions(completion)
    }

    @Test
    fun `허용 목록 밖 이메일은 ADMIN_ACCESS_DENIED이고 시도를 실패로 끝낸다`() {
        claimed()
        exchangeReturns("stranger@example.invalid")

        val result = service().complete(command())

        assertThat((result as AdminLoginResult.Failed).errorCode).isEqualTo(AdminAuthErrorCode.ACCESS_DENIED)
        verify(authorizations).fail(transactionId)
    }

    @Test
    fun `사용 중인 관리자 이메일은 세션과 이동 경로를 돌려주고 시도를 실패로 바꾸지 않는다`() {
        claimed()
        exchangeReturns("ops@example.invalid")
        val expiresAt = OffsetDateTime.now(clock).plusHours(12)
        `when`(completion.complete(transactionId, "ops@example.invalid")).thenReturn(AdminLoginSession("synthetic-session", expiresAt))

        val result = service().complete(command()) as AdminLoginResult.LoggedIn

        assertThat(result.sessionToken).isEqualTo("synthetic-session")
        assertThat(result.returnTo).isEqualTo("/bid-notices")
        verify(authorizations, never()).fail(transactionId)
    }

    @Test
    fun `완료 단계에서 예상 못 한 예외가 나면 시도를 실패로 끝내고 OAUTH_CALLBACK_FAILED다`() {
        claimed()
        exchangeReturns("ops@example.invalid")
        `when`(completion.complete(transactionId, "ops@example.invalid")).thenThrow(IllegalStateException("synthetic"))

        val result = service().complete(command())

        assertThat((result as AdminLoginResult.Failed).errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_CALLBACK_FAILED)
        verify(authorizations).fail(transactionId)
    }

    @Test
    fun `시도 확인 단계에서 예상 못 한 예외가 나도 OAUTH_CALLBACK_FAILED로 로그인 화면에 돌려보낸다`() {
        `when`(secrets.digestState("synthetic-state")).thenReturn("state-digest")
        `when`(authorizations.claim("state-digest", mapOf(transactionId to "b"), OAuthAuthorizationPurpose.ADMIN_LOGIN))
            .thenThrow(IllegalStateException("synthetic db failure"))

        val result = service().complete(command())

        assertThat((result as AdminLoginResult.Failed).errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_CALLBACK_FAILED)
        verifyNoInteractions(completion)
    }

    private fun service(properties: AdminAuthProperties = AdminAuthProperties(googleRedirectUri = callback)) =
        AdminLoginService(
            google,
            secrets,
            authorizations,
            completion,
            InternalReturnToPolicy(),
            GoogleOAuthProperties(
                clientId = "test-google-client",
                clientSecret = "test-google-secret",
                redirectUri = URI("http://localhost:8080/api/v1/auth/oauth/google/callback"),
            ),
            properties,
            clock,
        )

    private fun command(error: String? = null) =
        GoogleOAuthCallbackCommand("synthetic-code", "synthetic-state", mapOf(transactionId to "b"), error)

    private fun claimed() {
        `when`(secrets.digestState("synthetic-state")).thenReturn("state-digest")
        `when`(authorizations.claim("state-digest", mapOf(transactionId to "b"), OAuthAuthorizationPurpose.ADMIN_LOGIN))
            .thenReturn(ClaimedOAuthAuthorization(transactionId, "nonce-digest", "encrypted", "/bid-notices", "http://localhost:5173"))
        `when`(secrets.decryptPkceVerifier(transactionId, "encrypted")).thenReturn("verifier")
    }

    private fun exchangeReturns(email: String?) {
        `when`(google.exchangeAndVerify(any(GoogleCodeExchangeCommand::class.java) ?: GoogleCodeExchangeCommand("c", "v", "n")))
            .thenReturn(GoogleOAuthIdentity(SocialSubject.of("synthetic-subject"), email?.let(Email::of), null, null))
    }
}
