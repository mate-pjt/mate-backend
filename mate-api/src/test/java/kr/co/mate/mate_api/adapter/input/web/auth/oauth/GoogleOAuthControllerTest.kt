package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import jakarta.servlet.http.Cookie
import kr.co.mate.mate_api.application.port.input.auth.oauth.CompleteGoogleOAuthUseCase
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackResult
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthStartCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthStartResult
import kr.co.mate.mate_api.application.port.input.auth.oauth.StartGoogleOAuthUseCase
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.http.HttpHeaders
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.util.LinkedMultiValueMap
import java.net.URI
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class GoogleOAuthControllerTest {
    private val start = mock(StartGoogleOAuthUseCase::class.java)
    private val complete = mock(CompleteGoogleOAuthUseCase::class.java)
    private val controller =
        GoogleOAuthController(
            start,
            complete,
            OAuthAttemptCookieWriter(
                AuthenticationHttpProperties(ORIGIN, true, true, allowedFrontendOrigins = listOf(ORIGIN, OTHER_ORIGIN)),
                Clock.fixed(NOW.toInstant(), ZoneOffset.UTC),
            ),
            OAuthAttemptCookieReader(),
        )

    @Test
    fun `start writes only scoped attempt cookie and redirects to Google`() {
        `when`(start.start(anyStart())).thenReturn(GoogleOAuthStartResult(FLOW_ID, GOOGLE_URI, BINDING, NOW.plusMinutes(5)))
        val query = LinkedMultiValueMap<String, String>().apply { add("returnOrigin", ORIGIN) }
        val response = controller.authorize("/bids", query, MockHttpServletRequest())
        assertThat(response.statusCode.value()).isEqualTo(302)
        assertThat(response.headers.location).isEqualTo(GOOGLE_URI)
        assertThat(response.headers[HttpHeaders.SET_COOKIE])
            .singleElement()
            .asString()
            .startsWith("$COOKIE_NAME=$BINDING;")
            .contains("HttpOnly", "Secure", "SameSite=Lax", "Max-Age=300")
        assertThat(response.headers.cacheControl).isEqualTo("no-store")
        assertThat(response.headers.getFirst("Referrer-Policy")).isEqualTo("no-referrer")
    }

    @Test
    fun `missing or duplicate returnOrigin is rejected before start`() {
        listOf(emptyList(), listOf(""), listOf(ORIGIN, OTHER_ORIGIN)).forEach { origins ->
            val query = LinkedMultiValueMap<String, String>().apply { if (origins.isNotEmpty()) put("returnOrigin", origins) }
            assertThat(assertThrows<MateException> { controller.authorize("/bids", query, MockHttpServletRequest()) }.errorCode)
                .isEqualTo(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        }
        verifyNoInteractions(start)
    }

    @Test
    fun `existing callback retains same binding until stored completion deadline and returns its origin`() {
        `when`(complete.complete(anyCallback())).thenReturn(
            GoogleOAuthCallbackResult.ExistingAccount(7L, NOW.plusMinutes(5), "/bids?status=open&sort=recent", OTHER_ORIGIN, FLOW_ID),
        )
        val response = controller.callback("code", "state", null, request())
        assertThat(response.headers.location.toString()).isEqualTo(
            "$OTHER_ORIGIN/auth/callback?returnTo=/bids?status%3Dopen%26sort%3Drecent&flowId=$FLOW_ID",
        )
        assertThat(response.headers[HttpHeaders.SET_COOKIE])
            .singleElement()
            .asString()
            .startsWith("$COOKIE_NAME=$BINDING;")
            .contains("Max-Age=300")
            .doesNotContain("mate_refresh_token", "mate_oauth_session_completion")
        assertThat(response.headers.location.toString()).doesNotContain(BINDING, "accessToken", "code=", "state=")
    }

    @Test
    fun `new account callback keeps the same attempt cookie for the signup deadline`() {
        `when`(complete.complete(anyCallback())).thenReturn(
            GoogleOAuthCallbackResult.NewAccount(NOW.plusMinutes(15), "/bids", ORIGIN, FLOW_ID),
        )
        val response = controller.callback("code", "state", null, request())
        assertThat(response.headers.location.toString()).isEqualTo("$ORIGIN/auth/signup?returnTo=/bids&flowId=$FLOW_ID")
        assertThat(response.headers[HttpHeaders.SET_COOKIE])
            .singleElement()
            .asString()
            .startsWith("$COOKIE_NAME=$BINDING;")
            .contains("Max-Age=900", "Path=/api/v1/auth;", "HttpOnly", "SameSite=Lax")
            .doesNotContain("mate_social_signup", "mate_refresh_token")
    }

    @Test
    fun `verified provider failure redirects to saved frontend and clears its cookie`() {
        `when`(complete.complete(anyCallback())).thenReturn(
            GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE, OTHER_ORIGIN, FLOW_ID),
        )
        val response = controller.callback(null, "state", "raw-provider-error", request())
        assertThat(response.headers.location.toString())
            .isEqualTo("$OTHER_ORIGIN/auth/callback?error=OAUTH_PROVIDER_UNAVAILABLE")
            .doesNotContain("raw-provider-error")
        assertThat(response.headers[HttpHeaders.SET_COOKIE])
            .singleElement()
            .asString()
            .startsWith("$COOKIE_NAME=;")
            .contains("Max-Age=0")
    }

    @Test
    fun `untrusted callback propagates error without fallback redirect`() {
        `when`(complete.complete(anyCallback())).thenThrow(MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID))
        assertThat(assertThrows<MateException> { controller.callback("code", "state", null, request()) }.errorCode)
            .isEqualTo(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
    }

    private fun request() = MockHttpServletRequest().apply { setCookies(Cookie(COOKIE_NAME, BINDING)) }

    private fun anyStart(): GoogleOAuthStartCommand {
        any<GoogleOAuthStartCommand>()
        return GoogleOAuthStartCommand(null, ORIGIN)
    }

    private fun anyCallback(): GoogleOAuthCallbackCommand {
        any<GoogleOAuthCallbackCommand>()
        return GoogleOAuthCallbackCommand(null, null, emptyMap(), null)
    }

    private companion object {
        const val ORIGIN = "https://mate.example"
        const val OTHER_ORIGIN = "https://local.mate.example:3000"
        val FLOW_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000234")
        val COOKIE_NAME = "${OAuthAttemptCookieWriter.COOKIE_NAME_PREFIX}$FLOW_ID"
        val BINDING = "B".repeat(43)
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-09-28T00:00:00Z")
        val GOOGLE_URI: URI = URI("https://accounts.google.com/o/oauth2/v2/auth?client_id=test")
    }
}
