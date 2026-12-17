package kr.co.mate.mate_api.application.port.input.companyregistration

import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationBusinessNumberCorrectionChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationReuseMode
import java.util.UUID

/** 인증 Account가 현재 회사 등록 제안 snapshot을 조회하는 사용자 application 경계다. */
fun interface GetCompanyRegistrationProposalUseCase {
    /**
     * 계정 소유의 회사 등록 제안과 선택 가능성을 조회한다.
     * @param query 계정과 업로드 문서의 조회 식별값
     * @return 외부 REUSE를 합치기 제안으로 구분하는 등록 제안 결과
     * @throws kr.co.mate.mate_api.global.exception.MateException 소유권·문서·검증 상태가 유효하지 않으면 실패한다.
     */
    fun get(query: GetCompanyRegistrationProposalQuery): CompanyRegistrationProposalResult
}

/** 인증 Account와 UUID 제안 식별자로 조회 범위를 제한하는 입력이다. */
data class GetCompanyRegistrationProposalQuery(
    val accountId: Long,
    val proposalId: UUID,
) {
    init {
        require(accountId > 0L) { "Company registration proposal account ID must be positive" }
    }
}

/** 가입 화면에 필요한 검증 identity와 회사 profile 제안만 제공한다. */
class CompanyRegistrationProposalResult(
    val proposalId: UUID,
    val revision: Int,
    val documentId: UUID,
    val versionId: UUID,
    val businessNumber: String,
    val representativeName: String,
    val openingDate: String,
    val companyName: String,
    val baseAddress: String,
    val detailAddress: String?,
    val telephoneNumber: String?,
    val primaryIndustry: CompanyRegistrationProposalPrimaryIndustryResult?,
    val primaryIndustrySelectionRequired: Boolean,
    val companyProfile: SignupCompanyProfileResult,
    val performanceLookupFailed: Boolean,
    val publicInformationComparison: CompanyRegistrationPublicInformationComparisonResult? = null,
    val conflict: CompanyRegistrationConflictResult? = null,
    val businessNumberCorrection: CompanyRegistrationBusinessNumberCorrectionResult? = null,
) {
    override fun toString(): String =
        "CompanyRegistrationProposalResult(proposalId=$proposalId, revision=$revision, " +
            "documentId=$documentId, versionId=$versionId, values=[REDACTED])"
}

/** 현재 미인증 회사 번호와 증명서 번호가 다를 때 확인 화면에 필요한 최소 정보다. */
data class CompanyRegistrationBusinessNumberCorrectionResult(
    val currentCompanyId: Long,
    val currentCompanyName: String,
    val currentBusinessNumber: String,
    val certificateBusinessNumber: String,
    val decisionRequired: Boolean,
    val allowedChoices: Set<CompanyRegistrationBusinessNumberCorrectionChoice>,
)

/** 증명서 기본정보와 나라장터 공개값의 안내용 차이이며 저장값 선택에는 관여하지 않는다. */
data class CompanyRegistrationPublicInformationComparisonResult(
    val source: SignupCompanyProfileSource,
    val companyNameDiffers: Boolean?,
    val businessAddressDiffers: Boolean?,
)

/** 같은 사업자번호의 미인증 회사가 있을 때 선택에 필요한 최소 공개 정보다. */
data class CompanyRegistrationConflictResult(
    val existingCompanyId: Long,
    val existingCompanyName: String,
    val decisionRequired: Boolean,
    val allowedChoices: Set<CompanyRegistrationConflictChoice>,
    val reuseMode: CompanyRegistrationReuseMode? = null,
    val currentCompanyIndustrySelectionAllowed: Boolean = false,
)

/** 가입 화면에 기본 표시할 현재 active 주력 업종 한 건이다. */
class CompanyRegistrationProposalPrimaryIndustryResult(
    val code: String,
    val name: String,
) {
    override fun toString(): String = "CompanyRegistrationProposalPrimaryIndustryResult(values=[REDACTED])"
}
