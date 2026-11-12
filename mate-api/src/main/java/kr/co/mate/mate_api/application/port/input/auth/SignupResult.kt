package kr.co.mate.mate_api.application.port.input.auth

import kr.co.mate.mate_api.domain.common.vo.Email
import java.time.OffsetDateTime
import java.util.UUID

/** 가입 완료 후 HTTP 응답과 refresh cookie를 만들기 위한 Account·session·credential 결과다. */
class SignupResult(
    val accountId: Long,
    val email: Email,
    val loginSessionId: UUID,
    val accessToken: AuthenticationAccessToken,
    val refreshToken: BrowserRefreshToken,
    val refreshExpiresAt: OffsetDateTime,
    val nickname: String? = null,
) {
    /** access·refresh token 원문과 digest가 기본 문자열 출력에 포함되지 않게 한다. */
    override fun toString(): String = "SignupResult(accountId=$accountId, loginSessionId=$loginSessionId, credentials=[REDACTED])"
}
