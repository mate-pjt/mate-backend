package kr.co.mate.mate_api.adapter.input.web.companyregistration.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import kr.co.mate.mate_api.adapter.input.web.companyprofile.request.CreateCompanyCapabilityAssessmentRequest
import kr.co.mate.mate_api.adapter.input.web.companyprofile.request.StrictNullableBooleanDeserializer
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationManualCapability
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationManualProfile
import tools.jackson.databind.annotation.JsonDeserialize

/**
 * 가입 중 직접 입력한 값을 회사 등록 요청에 함께 싣는 선택 블록이다.
 * 시공능력평가는 회사 프로필 수기 생성 API와 같은 요청 타입을 그대로 써서 같은 입력 검증을 받는다.
 */
data class CompanyRegistrationManualProfileRequest(
    @field:Schema(description = "직접 입력한 시공능력평가. 회사 프로필 수기 생성 API 본문과 같다. 없으면 생략한다.", nullable = true)
    @field:Valid
    val constructionCapability: CreateCompanyCapabilityAssessmentRequest? = null,
    @field:Schema(
        description = "직접 입력한 인증 종류별 값. true=YES, false=NO, null=UNKNOWN. 넣은 종류만 저장한다.",
        nullable = true,
    )
    val publicCertifications: Map<ProcurementCompanyCertificationType, Boolean?>? = null,
    @field:Schema(description = "평가액 없이 답한 대표 면허 보유 여부. 평가액을 보내면 평가 안에만 기재한다.", nullable = true)
    @param:JsonDeserialize(using = StrictNullableBooleanDeserializer::class)
    val representativeLicense: Boolean? = null,
) {
    /** @return 평가액이 있을 때 대표 면허의 입력 위치가 평가 안으로 한정되면 true */
    @AssertTrue(message = "시공능력평가가 있으면 대표 면허는 해당 평가 안에서만 입력해 주세요.")
    @Schema(hidden = true)
    fun isLicensePlacementValid(): Boolean = constructionCapability == null || representativeLicense == null

    /** 검증된 요청 값을 application이 쓰는 수기 값으로 옮긴다. 인증 블록 생략은 빈 목록과 같다. */
    fun toDomain(): CompanyRegistrationManualProfile =
        CompanyRegistrationManualProfile(
            constructionCapability =
                constructionCapability?.let {
                    CompanyRegistrationManualCapability(
                        it.industryId,
                        it.assessmentSubjectName,
                        it.amountKrw,
                        it.assessmentYear,
                        it.representativeLicense,
                    )
                },
            publicCertifications = publicCertifications.orEmpty(),
            representativeLicense = representativeLicense,
        )

    override fun toString(): String = "CompanyRegistrationManualProfileRequest(values=[REDACTED])"
}
