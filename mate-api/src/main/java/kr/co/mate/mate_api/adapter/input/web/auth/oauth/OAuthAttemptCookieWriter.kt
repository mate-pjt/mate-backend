package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** 로그인을 시작한 브라우저인지 확인할 비밀값을 시도별 이름의 HttpOnly 쿠키로 만든다. */
@Component
class OAuthAttemptCookieWriter(
    private val properties: AuthenticationHttpProperties,
    private val clock: Clock,
) {
    /**
     * 로그인 시도별 브라우저 확인 쿠키를 만든다.
     *
     * @param flowId 저장한 로그인 시도의 ID
     * @param browserBinding 브라우저에 보관할 일회용 비밀값
     * @param expiresAt 시작 시 OAuth 인증 만료, 인증 후에는 DB에 기록한 로그인 또는 가입 완료의 절대 만료 시각
     * @return 남은 유효기간을 초 단위 Max-Age로 설정한 쿠키. 남은 시간이 1초 미만이면 null
     */
    fun write(
        flowId: UUID,
        browserBinding: String,
        expiresAt: OffsetDateTime,
    ): ResponseCookie? {
        val remainingSeconds = Duration.between(OffsetDateTime.now(clock), expiresAt).seconds
        if (remainingSeconds <= 0L) {
            return null
        }
        return ResponseCookie
            .from(cookieName(flowId), browserBinding)
            .httpOnly(true)
            .secure(properties.refreshCookieSecure)
            .sameSite("Lax")
            .path(COOKIE_PATH)
            .maxAge(remainingSeconds)
            .build()
    }

    /**
     * 지정한 로그인 시도의 쿠키를 만료시키는 응답용 쿠키를 만든다.
     *
     * @param flowId 콜백·로그인 완료·가입 완료 결과로 확인된 로그인 시도의 ID
     * @return 발급 때와 같은 이름·경로에 Max-Age=0을 설정한 쿠키. 응답에 담으면 브라우저가 해당 쿠키를 제거한다.
     */
    fun clear(flowId: UUID): ResponseCookie =
        ResponseCookie
            .from(cookieName(flowId), "")
            .httpOnly(true)
            .secure(properties.refreshCookieSecure)
            .sameSite("Lax")
            .path(COOKIE_PATH)
            .maxAge(Duration.ZERO)
            .build()

    private fun cookieName(flowId: UUID): String = "$COOKIE_NAME_PREFIX$flowId"

    companion object {
        const val COOKIE_NAME_PREFIX = "mate_oauth_attempt_"
        const val COOKIE_PATH = "/api/v1/auth"
    }
}
