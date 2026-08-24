package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime

/** OAuth 요청 브라우저를 callback에 다시 묶는 일회용 secret을 host-only HttpOnly cookie로 직렬화한다. */
@Component
class OAuthAttemptCookieWriter(
    private val properties: AuthenticationHttpProperties,
    private val clock: Clock,
) {
    /** OAuth 거래의 절대 만료까지 남은 시간만 cookie Max-Age로 사용한다. */
    fun write(
        browserBinding: String,
        expiresAt: OffsetDateTime,
    ): ResponseCookie? {
        val remainingSeconds = Duration.between(OffsetDateTime.now(clock), expiresAt).seconds
        if (remainingSeconds <= 0L) {
            return null
        }
        return ResponseCookie
            .from(COOKIE_NAME, browserBinding)
            .httpOnly(true)
            .secure(properties.refreshCookieSecure)
            .sameSite("Lax")
            .path(COOKIE_PATH)
            .maxAge(remainingSeconds)
            .build()
    }

    /** callback 처리 결과와 무관하게 현재 브라우저 바인딩 cookie를 즉시 제거한다. */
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
        const val COOKIE_NAME = "mate_oauth_attempt"
        const val COOKIE_PATH = "/api/v1/auth/oauth/google"
    }
}
