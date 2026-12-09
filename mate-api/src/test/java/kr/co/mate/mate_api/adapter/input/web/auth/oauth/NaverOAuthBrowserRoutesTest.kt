package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import jakarta.servlet.http.Cookie
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackResult
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthStartResult
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.http.HttpHeaders
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.net.URI
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class NaverOAuthBrowserRoutesTest {
    @ParameterizedTest
    @ValueSource(strings = ["https://dev.mate-bid.com", "https://local.mate-bid.com:3000"])
    fun `Naver routes bind provider server side and redirect without credentials`(origin: String) {
        val flow = UUID.randomUUID()
        val binding = "B".repeat(43)
        val now = OffsetDateTime.parse("2026-11-26T00:00:00Z")
        val uri = URI("https://nid.naver.com/oauth2/authorize")
        val mvc =
            MockMvcBuilders
                .standaloneSetup(
                    NaverOAuthController(
                        { start ->
                            assertThat(start.provider).isEqualTo(SocialAuthProvider.NAVER)
                            GoogleOAuthStartResult(flow, uri, binding, now.plusMinutes(5))
                        },
                        { callback ->
                            assertThat(callback.provider).isEqualTo(SocialAuthProvider.NAVER)
                            assertThat(callback.browserBinding[flow]).isEqualTo(binding)
                            GoogleOAuthCallbackResult.ExistingAccount(7L, now.plusMinutes(5), "/bids", origin, flow)
                        },
                        OAuthAttemptCookieWriter(
                            AuthenticationHttpProperties(origin, true, true, allowedFrontendOrigins = listOf(origin)),
                            Clock.fixed(now.toInstant(), ZoneOffset.UTC),
                        ),
                        OAuthAttemptCookieReader(),
                    ),
                ).build()
        val started = mvc.perform(get("/api/v1/auth/oauth/naver/authorizations").param("returnOrigin", origin)).andReturn().response
        assertThat(started.status).isEqualTo(302)
        assertThat(started.redirectedUrl).isEqualTo(uri.toString())
        assertThat(started.getHeader(HttpHeaders.SET_COOKIE)).contains("HttpOnly", "Secure")
        val callback =
            mvc
                .perform(
                    get("/api/v1/auth/oauth/naver/callback")
                        .param("code", "synthetic-code")
                        .param("state", "synthetic-state")
                        .cookie(Cookie("mate_oauth_attempt_$flow", binding)),
                ).andReturn()
                .response
        assertThat(callback.status).isEqualTo(302)
        assertThat(callback.redirectedUrl)
            .isEqualTo("$origin/auth/callback?returnTo=/bids&provider=naver&flowId=$flow")
            .doesNotContain(binding, "synthetic-code", "synthetic-state")
    }

    @Test
    fun `네이버가 설정되지 않으면 쿠키 없이 확인된 프론트로 미설정 오류를 돌려준다`() {
        val origin = "https://dev.mate-bid.com"
        val mvc =
            MockMvcBuilders
                .standaloneSetup(
                    NaverOAuthController(
                        { throw MateException(AuthenticationErrorCode.OAUTH_PROVIDER_NOT_CONFIGURED) },
                        { error("콜백은 호출되지 않아야 한다") },
                        OAuthAttemptCookieWriter(
                            AuthenticationHttpProperties(origin, true, true, allowedFrontendOrigins = listOf(origin)),
                            Clock.systemUTC(),
                        ),
                        OAuthAttemptCookieReader(),
                    ),
                ).build()
        val started = mvc.perform(get("/api/v1/auth/oauth/naver/authorizations").param("returnOrigin", origin)).andReturn().response
        assertThat(started.status).isEqualTo(302)
        assertThat(started.redirectedUrl).isEqualTo("$origin/auth/callback?error=OAUTH_PROVIDER_NOT_CONFIGURED&provider=naver")
        assertThat(started.getHeader(HttpHeaders.SET_COOKIE)).isNull()
        assertThat(started.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store")
    }
}
