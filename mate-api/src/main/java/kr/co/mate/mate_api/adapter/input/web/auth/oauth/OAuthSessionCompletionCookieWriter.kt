package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import kotlin.math.min

/** OAuth callback session credential을 전용 completion endpoint에만 보내는 짧은 host-only cookie로 직렬화한다. */
@Component
class OAuthSessionCompletionCookieWriter(
    private val properties: AuthenticationHttpProperties,
    private val authenticationProperties: AuthenticationProperties,
    private val clock: Clock,
) {
    /** refresh 절대 만료와 completion 최대 수명 중 더 짧은 값까지만 credential을 보존한다. */
    fun write(
        token: BrowserRefreshToken,
        refreshExpiresAt: OffsetDateTime,
    ): ResponseCookie? {
        val remainingSeconds = Duration.between(OffsetDateTime.now(clock), refreshExpiresAt).seconds
        if (remainingSeconds <= 0L) return null
        return ResponseCookie
            .from(COOKIE_NAME, token.value)
            .httpOnly(true)
            .secure(properties.refreshCookieSecure)
            .sameSite("Lax")
            .path(COOKIE_PATH)
            .maxAge(min(remainingSeconds, authenticationProperties.oauthSessionCompletionValidity.seconds))
            .build()
    }

    /** 전용 path의 completion cookie만 즉시 만료시키고 표준 refresh cookie에는 영향을 주지 않는다. */
    fun clear(): ResponseCookie =
        ResponseCookie
            .from(COOKIE_NAME, "")
            .httpOnly(true)
            .secure(properties.refreshCookieSecure)
            .sameSite("Lax")
            .path(COOKIE_PATH)
            .maxAge(Duration.ZERO)
            .build()

    companion object {
        const val COOKIE_NAME = "mate_oauth_session_completion"
        const val COOKIE_PATH = "/api/v1/auth/oauth/google/session-completions"
    }
}
