package kr.co.mate.mate_api.application.port.out.auth.command

import java.time.OffsetDateTime

/** JWT 원문과 한 번 고정한 검증 시각을 crypto adapter로 전달한다. */
class AccessTokenVerifyCommand(
    val accessToken: String,
    val verifiedAt: OffsetDateTime,
) {
    /** JWT 원문 대신 검증 시각만 안전하게 표시한다. */
    override fun toString(): String = "AccessTokenVerifyCommand(accessToken=[REDACTED], verifiedAt=$verifiedAt)"
}
