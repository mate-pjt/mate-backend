package kr.co.mate.mate_api.adapter.input.web.auth.response

import kr.co.mate.mate_api.application.port.input.auth.AuthenticationCompanyMembership
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.application.port.input.auth.RefreshResult
import kr.co.mate.mate_api.application.port.input.auth.SignupResult

/** signup·login·refresh가 공유할 최종 인증 응답 shape다. */
class AuthenticationResponse(
    val accessToken: String,
    val tokenType: String,
    val expiresInSeconds: Long,
    val account: AuthenticatedAccountResponse,
    val companyContext: CompanyContextResponse?,
    val companyOnboarding: CompanyOnboardingResponse,
) {
    /** access JWT 원문이 response 객체 문자열 출력에 포함되지 않게 한다. */
    override fun toString(): String =
        "AuthenticationResponse(accessToken=[REDACTED], accountId=${account.id}, companyContext=$companyContext)"
}

/** 인증 응답에 필요한 최소 Account 식별 정보다. */
class AuthenticatedAccountResponse(
    val id: Long,
    val email: String,
    val nickname: String?,
)

/** 활성 회사 membership이 있을 때만 채워질 회사·역할 문맥이다. */
class CompanyContextResponse(
    val companyId: Long,
    val role: String,
)

/** 회사 등록 전 사용자가 수행할 수 있는 onboarding 동작을 전달한다. */
class CompanyOnboardingResponse(
    val status: CompanyOnboardingStatus,
    val availableActions: List<CompanyOnboardingAction>,
)

enum class CompanyOnboardingStatus {
    NOT_STARTED,
    COMPLETED,
}

enum class CompanyOnboardingAction {
    START_NOW,
    FIND_COMPANY,
    REGISTER_COMPANY,
}

/** 신규 가입 결과를 회사 미등록 상태의 공통 인증 응답으로 변환한다. */
fun SignupResult.toAuthenticationResponse(accessTokenExpiresInSeconds: Long): AuthenticationResponse =
    AuthenticationResponse(
        accessToken = accessToken.value,
        tokenType = "Bearer",
        expiresInSeconds = accessTokenExpiresInSeconds,
        account = AuthenticatedAccountResponse(accountId, email.value, nickname),
        companyContext = null,
        companyOnboarding =
            CompanyOnboardingResponse(
                status = CompanyOnboardingStatus.NOT_STARTED,
                availableActions =
                    listOf(
                        CompanyOnboardingAction.START_NOW,
                        CompanyOnboardingAction.FIND_COMPANY,
                        CompanyOnboardingAction.REGISTER_COMPANY,
                    ),
            ),
    )

/** 로그인 결과를 활성 membership 유무에 맞는 공통 인증 응답으로 변환한다. */
fun LoginResult.toAuthenticationResponse(accessTokenExpiresInSeconds: Long): AuthenticationResponse {
    val membership = companyMembership
    return AuthenticationResponse(
        accessToken = accessToken.value,
        tokenType = "Bearer",
        expiresInSeconds = accessTokenExpiresInSeconds,
        account = AuthenticatedAccountResponse(accountId, email.value, nickname),
        companyContext = membership?.let { CompanyContextResponse(it.companyId, it.role.name) },
        companyOnboarding = membership.toOnboardingResponse(),
    )
}

/** Refresh 결과를 로그인과 동일한 Account·회사 문맥의 공통 인증 응답으로 변환한다. */
fun RefreshResult.toAuthenticationResponse(accessTokenExpiresInSeconds: Long): AuthenticationResponse {
    val membership = companyMembership
    return AuthenticationResponse(
        accessToken = accessToken.value,
        tokenType = "Bearer",
        expiresInSeconds = accessTokenExpiresInSeconds,
        account = AuthenticatedAccountResponse(accountId, email.value, nickname),
        companyContext = membership?.let { CompanyContextResponse(it.companyId, it.role.name) },
        companyOnboarding = membership.toOnboardingResponse(),
    )
}

/** 활성 membership 유무를 회사 온보딩 상태와 허용 동작으로 변환한다. */
private fun AuthenticationCompanyMembership?.toOnboardingResponse(): CompanyOnboardingResponse =
    if (this == null) {
        CompanyOnboardingResponse(
            status = CompanyOnboardingStatus.NOT_STARTED,
            availableActions =
                listOf(
                    CompanyOnboardingAction.START_NOW,
                    CompanyOnboardingAction.FIND_COMPANY,
                    CompanyOnboardingAction.REGISTER_COMPANY,
                ),
        )
    } else {
        CompanyOnboardingResponse(
            status = CompanyOnboardingStatus.COMPLETED,
            availableActions = listOf(CompanyOnboardingAction.START_NOW),
        )
    }
