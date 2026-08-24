package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import kr.co.mate.mate_api.adapter.input.web.auth.socialsignup.SocialSignupCookieWriter
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.oauth.CompleteGoogleOAuthUseCase
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackResult
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthStartCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthStartResult
import kr.co.mate.mate_api.application.port.input.auth.oauth.StartGoogleOAuthUseCase
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie
import java.net.URI
import java.time.OffsetDateTime
import java.util.UUID

class GoogleOAuthControllerTest {
    private val start = mock(StartGoogleOAuthUseCase::class.java)
    private val complete = mock(CompleteGoogleOAuthUseCase::class.java)
    private val oauthCookieWriter = mock(OAuthAttemptCookieWriter::class.java)
    private val completionCookieWriter = mock(OAuthSessionCompletionCookieWriter::class.java)
    private val signupCookieWriter = mock(SocialSignupCookieWriter::class.java)
    private val controller =
        GoogleOAuthController(
            start,
            complete,
            oauthCookieWriter,
            completionCookieWriter,
            signupCookieWriter,
            AuthenticationHttpProperties("https://mate.example", true, true),
        )

    @Test
    fun `authorization redirects to Google and writes only HttpOnly browser binding cookie`() {
        val result = GoogleOAuthStartResult(GOOGLE_URI, "browser-binding", EXPIRES_AT)
        `when`(start.start(anyStartCommand())).thenReturn(result)
        `when`(oauthCookieWriter.write("browser-binding", EXPIRES_AT)).thenReturn(OAUTH_COOKIE)

        val response = controller.authorize("/bids?tab=overview")

        assertThat(response.statusCode.value()).isEqualTo(302)
        assertThat(response.headers.location).isEqualTo(GOOGLE_URI)
        assertThat(response.headers.getValuesAsList(HttpHeaders.SET_COOKIE).single()).contains("mate_oauth_attempt=")
    }

    @Test
    fun `existing account callback sets only completion cookie and redirects without access token`() {
        val result =
            GoogleOAuthCallbackResult.ExistingAccount(
                7L,
                SESSION_ID,
                BrowserRefreshToken(SESSION_ID, REFRESH_VALUE),
                EXPIRES_AT,
                "/bids?tab=overview",
            )
        `when`(complete.complete(anyCallbackCommand())).thenReturn(result)
        `when`(oauthCookieWriter.clear()).thenReturn(CLEAR_OAUTH_COOKIE)
        `when`(completionCookieWriter.write(result.refreshToken, EXPIRES_AT)).thenReturn(COMPLETION_COOKIE)

        val response = controller.callback("code", "state", null, "browser-binding")

        assertThat(response.headers.location.toString())
            .isEqualTo("https://mate.example/auth/callback?returnTo=/bids?tab%3Doverview")
        assertThat(response.headers[HttpHeaders.SET_COOKIE])
            .hasSize(2)
            .anySatisfy { cookie -> assertThat(cookie).startsWith("mate_oauth_attempt=") }
            .anySatisfy { cookie -> assertThat(cookie).startsWith("mate_oauth_session_completion=") }
        assertThat(response.headers[HttpHeaders.SET_COOKIE]).noneSatisfy { cookie ->
            assertThat(cookie).startsWith("mate_refresh_token=")
        }
        assertThat(response.headers.location.toString()).doesNotContain(REFRESH_VALUE, "accessToken")
    }

    @Test
    fun `new account and failure redirects expose neither Google subject nor provider detail`() {
        `when`(oauthCookieWriter.clear()).thenReturn(CLEAR_OAUTH_COOKIE)
        `when`(complete.complete(anyCallbackCommand())).thenReturn(
            GoogleOAuthCallbackResult.NewAccount("signup-secret", EXPIRES_AT, "/bids"),
        )
        `when`(signupCookieWriter.write("signup-secret", EXPIRES_AT)).thenReturn(SIGNUP_COOKIE)
        val signupResponse = controller.callback("code", "state", null, "binding")
        assertThat(signupResponse.headers.location.toString())
            .isEqualTo("https://mate.example/auth/signup?returnTo=/bids")
            .doesNotContain("signup-secret")
        assertThat(signupResponse.headers[HttpHeaders.SET_COOKIE])
            .anySatisfy { cookie -> assertThat(cookie).startsWith("mate_social_signup=") }

        `when`(complete.complete(anyCallbackCommand())).thenReturn(
            GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE),
        )
        val failureResponse = controller.callback(null, "state", "raw_google_error", "binding")
        assertThat(failureResponse.headers.location.toString())
            .isEqualTo("https://mate.example/auth/callback?error=OAUTH_PROVIDER_UNAVAILABLE")
            .doesNotContain("raw_google_error")
    }

    private fun anyStartCommand(): GoogleOAuthStartCommand {
        any<GoogleOAuthStartCommand>()
        return GoogleOAuthStartCommand(null)
    }

    private fun anyCallbackCommand(): GoogleOAuthCallbackCommand {
        any<GoogleOAuthCallbackCommand>()
        return GoogleOAuthCallbackCommand(null, null, null, null)
    }

    private companion object {
        val GOOGLE_URI: URI = URI("https://accounts.google.com/o/oauth2/v2/auth?client_id=test")
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val EXPIRES_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-31T03:00:00Z")
        const val REFRESH_VALUE =
            "00000000-0000-0000-0000-000000000149.RRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRR"
        val OAUTH_COOKIE: ResponseCookie =
            ResponseCookie
                .from(
                    "mate_oauth_attempt",
                    "browser-binding",
                ).httpOnly(true)
                .secure(true)
                .path("/api/v1/auth/oauth/google")
                .build()
        val CLEAR_OAUTH_COOKIE: ResponseCookie =
            ResponseCookie
                .from("mate_oauth_attempt", "")
                .httpOnly(true)
                .secure(true)
                .path("/api/v1/auth/oauth/google")
                .maxAge(0)
                .build()
        val COMPLETION_COOKIE: ResponseCookie =
            ResponseCookie
                .from("mate_oauth_session_completion", REFRESH_VALUE)
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path("/api/v1/auth/oauth/google/session-completions")
                .build()
        val SIGNUP_COOKIE: ResponseCookie =
            ResponseCookie
                .from(
                    "mate_social_signup",
                    "signup-secret",
                ).httpOnly(true)
                .secure(true)
                .path("/api/v1/auth/social-signups")
                .build()
    }
}
