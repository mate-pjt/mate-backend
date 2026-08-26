package kr.co.mate.mate_api.adapter.input.web.companyregistration.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.adapter.input.web.company.request.StrictPreferredBidNoticeAmountRangeDeserializer
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import tools.jackson.databind.annotation.JsonDeserialize
import java.util.UUID

/** 공식 proposal의 identity를 제외하고 사용자가 확인한 회사 profile과 희망 공고 금액대를 받는 등록 요청이다. */
data class CreateCompanyRegistrationRequest(
    val proposalId: UUID,
    val documentId: UUID,
    val versionId: UUID,
    @field:Positive
    val revision: Int,
    @field:NotBlank
    @field:Size(max = 200)
    val companyName: String,
    @field:Size(max = 500)
    val baseAddress: String?,
    @field:Size(max = 500)
    val detailAddress: String?,
    @field:Size(max = 30)
    val telephoneNumber: String?,
    @field:NotBlank
    @field:Size(max = 20)
    val primaryIndustryCode: String,
    @param:JsonDeserialize(using = StrictPreferredBidNoticeAmountRangeDeserializer::class)
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange? = null,
    val representative: Boolean,
    @field:Size(max = 30)
    val positionName: String?,
    val conflictChoice: CompanyRegistrationConflictChoice? = null,
) {
    override fun toString(): String =
        "CreateCompanyRegistrationRequest(proposalId=$proposalId, documentId=$documentId, " +
            "versionId=$versionId, revision=$revision, values=[REDACTED])"
}
