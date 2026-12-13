package kr.co.mate.mate_api.adapter.input.web.companyregistration.request

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.adapter.input.web.company.request.StrictPreferredBidNoticeAmountRangeDeserializer
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationBusinessNumberCorrectionChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import tools.jackson.databind.annotation.JsonDeserialize
import java.util.UUID

/** 공식 proposal 식별자와 증명서에 없는 전화번호·사용자 선택값만 받는 등록 요청이다. */
data class CreateCompanyRegistrationRequest(
    val proposalId: UUID,
    val documentId: UUID,
    val versionId: UUID,
    @field:Positive
    val revision: Int,
    @field:Size(max = 30)
    val telephoneNumber: String?,
    @field:NotBlank
    @field:Size(max = 20)
    val primaryIndustryCode: String,
    @param:JsonDeserialize(using = StrictPreferredBidNoticeAmountRangeDeserializer::class)
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange? = null,
    val representative: Boolean? = null,
    @field:Size(max = 30)
    val positionName: String?,
    val conflictChoice: CompanyRegistrationConflictChoice? = null,
    val businessNumberCorrectionChoice: CompanyRegistrationBusinessNumberCorrectionChoice? = null,
    @field:Valid
    val manualProfile: CompanyRegistrationManualProfileRequest? = null,
    /** 신규 회사의 전체 보유 업종. 생략하면 기존 수집 결과를 적용한다. */
    val industryCodes: List<String?>? = null,
    /** 현재 회사 인증을 명시할 때만 보내며, 대표 여부와 직급은 보내지 않는다. */
    @field:Positive
    val verifyCurrentCompanyId: Long? = null,
) {
    override fun toString(): String =
        "CreateCompanyRegistrationRequest(proposalId=$proposalId, documentId=$documentId, " +
            "versionId=$versionId, revision=$revision, values=[REDACTED])"
}
