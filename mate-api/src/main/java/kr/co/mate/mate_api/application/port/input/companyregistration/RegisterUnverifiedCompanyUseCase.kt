package kr.co.mate.mate_api.application.port.input.companyregistration

import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationManualProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import java.util.UUID

/** 완료된 사업자번호 connection으로 미인증 회사와 최초 ADMIN을 만드는 입력 경계다. */
fun interface RegisterUnverifiedCompanyUseCase {
    /**
     * 미인증 회사와 최초 ADMIN을 만든다. 수기 값이 있으면 같은 transaction에서 함께 저장하고,
     * 수기 값 저장이 실패하면 회사도 만들지 않는다.
     * @param command 현재 연결과 소속 선택, 선택 입력인 수기 값
     * @return 만든 회사와 최초 소속. 같은 key 재요청이면 처음 결과
     */
    fun register(command: RegisterUnverifiedCompanyCommand): RegisteredUnverifiedCompanyResult
}

/** 공개 회사값은 받지 않고 사용자가 정한 회사 소속 정보만 application에 전달한다. */
data class RegisterUnverifiedCompanyCommand(
    val accountId: Long,
    val idempotencyKey: UUID,
    val connectionId: UUID,
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
    val representative: Boolean,
    val positionName: String?,
    /** 공개 실적 조회 실패로 직접 입력한 값. null이면 수기 값을 저장하지 않는다. */
    val manualProfile: CompanyRegistrationManualProfile? = null,
    val primaryIndustryCode: String? = null,
    /** 신규 회사의 전체 보유 업종. 생략하면 기존 수집 결과를 적용한다. */
    val industryCodes: List<String?>? = null,
) {
    init {
        require(accountId > 0L) { "Unverified company registration account ID must be positive" }
    }
}

data class RegisteredUnverifiedCompanyResult(
    val companyId: Long,
    val membershipId: Long,
    val role: CompanyRole,
    val verificationStatus: CompanyVerificationStatus,
    val positionId: Long,
    val positionName: String,
    val representative: Boolean,
)
