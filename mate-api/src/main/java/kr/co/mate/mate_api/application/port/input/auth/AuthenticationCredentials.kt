package kr.co.mate.mate_api.application.port.input.auth

import java.time.OffsetDateTime
import java.util.UUID

/** HTTP 인증 응답까지 access JWT 원문과 만료 시각을 비노출 상태로 전달한다. */
class AuthenticationAccessToken(
    val value: String,
    val expiresAt: OffsetDateTime,
) {
    /** JWT 원문을 문자열 출력에서 숨긴다. */
    override fun toString(): String = "AuthenticationAccessToken(value=[REDACTED], expiresAt=$expiresAt)"
}

/** signup·login·refresh가 HTTP cookie 작성까지 공유하는 브라우저 refresh credential이다. */
class BrowserRefreshToken(
    val sessionId: UUID,
    val value: String,
) {
    /** refresh token 원문을 문자열 출력에서 숨긴다. */
    override fun toString(): String = "BrowserRefreshToken(sessionId=$sessionId, value=[REDACTED])"
}
