package kr.co.mate.mate_api.adapter.input.web.companyregistration.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import java.util.UUID

/** 공식 proposal에서 읽은 identity를 제외하고 사용자가 확인할 회사 profile만 받는 등록 요청이다. */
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
) {
    override fun toString(): String =
        "CreateCompanyRegistrationRequest(proposalId=$proposalId, documentId=$documentId, " +
            "versionId=$versionId, revision=$revision, values=[REDACTED])"
}
