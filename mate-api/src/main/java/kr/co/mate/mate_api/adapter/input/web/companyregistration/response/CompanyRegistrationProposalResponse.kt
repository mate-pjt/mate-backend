package kr.co.mate.mate_api.adapter.input.web.companyregistration.response

import kr.co.mate.mate_api.application.port.input.companyregistration.CompanyRegistrationProposalResult
import java.util.UUID

/** 내부 검증 상태와 업종 후보를 제외한 가입 화면용 회사 등록 제안 응답이다. */
class CompanyRegistrationProposalResponse(
    val proposalId: UUID,
    val revision: Int,
    val documentId: UUID,
    val versionId: UUID,
    val businessNumber: String,
    val representativeName: String,
    val openingDate: String,
    val companyName: String?,
    val baseAddress: String?,
    val detailAddress: String?,
    val telephoneNumber: String?,
    val primaryIndustry: CompanyRegistrationProposalPrimaryIndustryResponse?,
    val primaryIndustrySelectionRequired: Boolean,
    val companyProfile: SignupCompanyProfileResponse,
) {
    override fun toString(): String =
        "CompanyRegistrationProposalResponse(proposalId=$proposalId, revision=$revision, " +
            "documentId=$documentId, versionId=$versionId, values=[REDACTED])"
}

/** 내부 업종 ID 없이 code와 이름만 제공하는 주력 업종 응답이다. */
class CompanyRegistrationProposalPrimaryIndustryResponse(
    val code: String,
    val name: String,
) {
    override fun toString(): String = "CompanyRegistrationProposalPrimaryIndustryResponse(values=[REDACTED])"
}

/** application 결과를 추가 판단 없이 공개 응답으로 변환한다. */
fun CompanyRegistrationProposalResult.toResponse(): CompanyRegistrationProposalResponse =
    CompanyRegistrationProposalResponse(
        proposalId = proposalId,
        revision = revision,
        documentId = documentId,
        versionId = versionId,
        businessNumber = businessNumber,
        representativeName = representativeName,
        openingDate = openingDate,
        companyName = companyName,
        baseAddress = baseAddress,
        detailAddress = detailAddress,
        telephoneNumber = telephoneNumber,
        primaryIndustry = primaryIndustry?.let { CompanyRegistrationProposalPrimaryIndustryResponse(it.code, it.name) },
        primaryIndustrySelectionRequired = primaryIndustrySelectionRequired,
        companyProfile = companyProfile.toResponse(),
    )
