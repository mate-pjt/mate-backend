package kr.co.mate.mate_api.application.port.out.auth.result

import java.time.OffsetDateTime

/** HTTP 응답을 만들 때까지 access JWT 원문과 정확한 만료 시각을 call scope에서 전달한다. */
class IssuedAccessToken(
    val value: String,
    val expiresAt: OffsetDateTime,
) {
    /** JWT 원문이 로그나 예외 문자열에 노출되지 않게 한다. */
    override fun toString(): String = "IssuedAccessToken(value=[REDACTED], expiresAt=$expiresAt)"
}
