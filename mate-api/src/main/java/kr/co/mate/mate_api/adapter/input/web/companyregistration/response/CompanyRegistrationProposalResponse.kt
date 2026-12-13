package kr.co.mate.mate_api.adapter.input.web.companyregistration.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.companyregistration.CompanyRegistrationProposalResult
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationReuseMode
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
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val companyName: String,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val baseAddress: String,
    val detailAddress: String?,
    val telephoneNumber: String?,
    val primaryIndustry: CompanyRegistrationProposalPrimaryIndustryResponse?,
    val primaryIndustrySelectionRequired: Boolean,
    val companyProfile: SignupCompanyProfileResponse,
    @field:Schema(
        description = "평가액이 없고 가입 실적 조회가 최종 실패하면 true입니다. 자료가 없거나 조회 중이면 false입니다.",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val performanceLookupFailed: Boolean,
    val publicInformationComparison: CompanyRegistrationPublicInformationComparisonResponse?,
    val conflict: CompanyRegistrationConflictResponse? = null,
    val businessNumberCorrection: CompanyRegistrationBusinessNumberCorrectionResponse? = null,
) {
    override fun toString(): String =
        "CompanyRegistrationProposalResponse(proposalId=$proposalId, revision=$revision, " +
            "documentId=$documentId, versionId=$versionId, values=[REDACTED])"
}

/** 다른 사업자번호를 현재 미인증 회사에 반영하기 전 사용자에게 보여줄 비교 정보다. */
data class CompanyRegistrationBusinessNumberCorrectionResponse(
    val currentCompanyId: Long,
    val currentCompanyName: String,
    val currentBusinessNumber: String,
    val certificateBusinessNumber: String,
    val decisionRequired: Boolean,
    val allowedChoices: Set<String>,
)

/** 나라장터 공개정보가 있을 때만 내려주는 증명서 기본정보 비교 응답이다. */
data class CompanyRegistrationPublicInformationComparisonResponse(
    val source: String,
    val companyNameDiffers: Boolean?,
    val businessAddressDiffers: Boolean?,
)

/** 기존 회사 선택 화면에 회사 식별값과 가능한 동작만 제공한다. */
data class CompanyRegistrationConflictResponse(
    val existingCompanyId: Long,
    val existingCompanyName: String,
    val decisionRequired: Boolean,
    val allowedChoices: Set<String>,
    val reuseMode: CompanyRegistrationReuseMode? = null,
    val currentCompanyIndustrySelectionAllowed: Boolean = false,
)

/** 내부 업종 ID 없이 code와 이름만 제공하는 주력 업종 응답이다. */
class CompanyRegistrationProposalPrimaryIndustryResponse(
    val code: String,
    val name: String,
) {
    override fun toString(): String = "CompanyRegistrationProposalPrimaryIndustryResponse(values=[REDACTED])"
}

/**
 * application 결과를 추가 판단 없이 공개 응답으로 변환한다.
 * @receiver 현재 계정의 등록 선택 가능성을 판정한 회사 등록 제안
 * @return REUSE 선택의 자기 회사 인증·외부 합치기 제안 의미를 포함한 공개 응답
 */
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
        performanceLookupFailed = performanceLookupFailed,
        publicInformationComparison =
            publicInformationComparison?.let {
                CompanyRegistrationPublicInformationComparisonResponse(
                    source = it.source.name,
                    companyNameDiffers = it.companyNameDiffers,
                    businessAddressDiffers = it.businessAddressDiffers,
                )
            },
        conflict =
            conflict?.let {
                CompanyRegistrationConflictResponse(
                    existingCompanyId = it.existingCompanyId,
                    existingCompanyName = it.existingCompanyName,
                    decisionRequired = it.decisionRequired,
                    allowedChoices = it.allowedChoices.mapTo(linkedSetOf()) { choice -> choice.name },
                    reuseMode = it.reuseMode,
                    currentCompanyIndustrySelectionAllowed = it.currentCompanyIndustrySelectionAllowed,
                )
            },
        businessNumberCorrection =
            businessNumberCorrection?.let {
                CompanyRegistrationBusinessNumberCorrectionResponse(
                    currentCompanyId = it.currentCompanyId,
                    currentCompanyName = it.currentCompanyName,
                    currentBusinessNumber = it.currentBusinessNumber,
                    certificateBusinessNumber = it.certificateBusinessNumber,
                    decisionRequired = it.decisionRequired,
                    allowedChoices = it.allowedChoices.mapTo(linkedSetOf()) { choice -> choice.name },
                )
            },
    )
