package kr.co.mate.mate_api.application.port.input.auth

import kr.co.mate.mate_api.domain.common.vo.Email
import java.time.OffsetDateTime
import java.util.UUID

/** Refresh 성공 후 공통 인증 응답과 교체 cookie를 만들기 위한 결과다. */
class RefreshResult(
    val accountId: Long,
    val email: Email,
    val loginSessionId: UUID,
    val accessToken: AuthenticationAccessToken,
    val refreshToken: BrowserRefreshToken,
    val refreshExpiresAt: OffsetDateTime,
    val companyMembership: AuthenticationCompanyMembership?,
    val nickname: String? = null,
) {
    /** access·refresh credential 원문이 결과 문자열 출력에 포함되지 않게 한다. */
    override fun toString(): String =
        "RefreshResult(accountId=$accountId, loginSessionId=$loginSessionId, " +
            "companyMembership=$companyMembership, credentials=[REDACTED])"
}
