package kr.co.mate.mate_api.application.port.input.auth

import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import java.time.OffsetDateTime
import java.util.UUID

/** 로그인 완료 후 공통 인증 응답과 refresh cookie를 만들기 위한 결과다. */
class LoginResult(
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
        "LoginResult(accountId=$accountId, loginSessionId=$loginSessionId, companyMembership=$companyMembership, credentials=[REDACTED])"
}

/** 인증 응답에 필요한 활성 회사 membership 최소 정보다. */
data class AuthenticationCompanyMembership(
    val companyId: Long,
    val role: CompanyRole,
)
