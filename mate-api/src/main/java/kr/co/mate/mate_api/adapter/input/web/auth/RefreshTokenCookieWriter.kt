package kr.co.mate.mate_api.adapter.input.web.auth

import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime

/** refresh credential을 응답 body가 아닌 host-only HttpOnly cookie로 직렬화한다. */
@Component
class RefreshTokenCookieWriter(
    private val properties: AuthenticationHttpProperties,
    private val clock: Clock,
) {
    /** DB absolute 만료까지 남은 초만 Max-Age로 사용하고 이미 만료된 credential에는 cookie를 쓰지 않는다. */
    fun write(
        token: BrowserRefreshToken,
        refreshExpiresAt: OffsetDateTime,
    ): ResponseCookie? {
        val remainingSeconds = Duration.between(OffsetDateTime.now(clock), refreshExpiresAt).seconds
        if (remainingSeconds <= 0L) {
            return null
        }
        return ResponseCookie
            .from(COOKIE_NAME, token.value)
            .httpOnly(true)
            .secure(properties.refreshCookieSecure)
            .sameSite("Lax")
            .path(COOKIE_PATH)
            .maxAge(remainingSeconds)
            .build()
    }

    /** 현재 요청의 host-only refresh cookie를 즉시 만료시키는 Set-Cookie 값을 만든다. */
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
        const val COOKIE_NAME = "mate_refresh_token"
        const val COOKIE_PATH = "/api/v1/auth"
    }
}
