package kr.co.mate.mate_api.adapter.input.web.auth.socialsignup

import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime

/** 소셜 가입 ticket 원문을 가입 API에만 전송되는 host-only HttpOnly cookie로 직렬화한다. */
@Component
class SocialSignupCookieWriter(
    private val properties: AuthenticationHttpProperties,
    private val clock: Clock,
) {
    /** 절대 만료 시각까지 유효한 ticket만 cookie로 발급한다. */
    fun write(
        signupToken: String,
        expiresAt: OffsetDateTime,
    ): ResponseCookie? {
        val remainingSeconds = Duration.between(OffsetDateTime.now(clock), expiresAt).seconds
        if (remainingSeconds <= 0L) return null
        return cookie(signupToken, Duration.ofSeconds(remainingSeconds))
    }

    /** 만료·소비·형식 오류 ticket을 브라우저에서 즉시 제거한다. */
    fun clear(): ResponseCookie = cookie("", Duration.ZERO)

    private fun cookie(
        value: String,
        maxAge: Duration,
    ): ResponseCookie =
        ResponseCookie
            .from(COOKIE_NAME, value)
            .httpOnly(true)
            .secure(properties.refreshCookieSecure)
            .sameSite("Lax")
            .path(COOKIE_PATH)
            .maxAge(maxAge)
            .build()

    companion object {
        const val COOKIE_NAME = "mate_social_signup"
        const val COOKIE_PATH = "/api/v1/auth/social-signups"
    }
}
