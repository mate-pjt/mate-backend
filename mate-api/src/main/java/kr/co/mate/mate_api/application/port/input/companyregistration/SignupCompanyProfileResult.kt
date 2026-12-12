package kr.co.mate.mate_api.application.port.input.companyregistration

import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyEvidenceStatus
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** 번호 조회와 문서 확인 화면이 같은 의미로 표시하는 가입용 회사 profile이다. */
class SignupCompanyProfileResult(
    val businessNumber: String,
    val businessNumberSource: SignupCompanyProfileSource,
    val companyName: String?,
    val representativeName: String?,
    val representativeNameSource: SignupCompanyProfileSource?,
    val openingDate: String?,
    val openingDateSource: SignupCompanyProfileSource?,
    val baseAddress: String?,
    val detailAddress: String?,
    val telephoneNumber: String?,
    val companyInformationSource: SignupCompanyProfileSource?,
    val companyInformationCheckedAt: OffsetDateTime?,
    val primaryIndustry: SignupCompanyPrimaryIndustryResult?,
    val primaryIndustrySource: SignupCompanyProfileSource?,
    val capability: SignupCompanyCapabilityResult,
    val certifications: Map<ProcurementCompanyCertificationType, SignupCompanyCertificationResult>,
    val telephoneNumberSource: SignupCompanyProfileSource? = companyInformationSource,
    val registeredIndustries: List<SignupRegisteredIndustryResult> = emptyList(),
) {
    init {
        require(certifications.keys == ProcurementCompanyCertificationType.entries.toSet()) {
            "Signup company profile must contain the exact certification types"
        }
    }

    override fun toString(): String =
        "SignupCompanyProfileResult(businessNumberSource=$businessNumberSource, " +
            "capabilityStatus=${capability.representativeLicenseStatus}, values=[REDACTED])"
}

/** 두 가입 경로가 공통으로 표시하는 주력 업종 code와 이름이다. */
data class SignupCompanyPrimaryIndustryResult(
    val code: String,
    val name: String,
)

/** 가입 화면의 시공능력 카드 한 건이며 보고서에 없는 평가연도는 만들지 않는다. */
data class SignupCompanyCapabilityResult(
    val amountKrw: BigDecimal?,
    val assessmentYear: Int?,
    val representativeLicenseStatus: SignupCompanyEvidenceStatus,
    val source: SignupCompanyProfileSource?,
    val sourceSnapshotDate: LocalDate?,
)

/** 기업 인증 한 종류의 tri-state와 실제 확인 근거다. */
data class SignupCompanyCertificationResult(
    val status: SignupCompanyEvidenceStatus,
    val source: SignupCompanyProfileSource?,
    val sourceSnapshotDate: LocalDate?,
)

/** 가입 확인값을 사용자가 입력했는지 어느 공개·검증 자료에서 확인했는지 구분한다. */
enum class SignupCompanyProfileSource {
    USER_INPUT,
    BUSINESS_REGISTRATION_CERTIFICATE,
    NARA_COMPANY,
    G2B_REPORT,
}

/** 가입 확인 시 선택할 수 있는 활성 업종이다. */
data class SignupRegisteredIndustryResult(
    val industryId: Long,
    val code: String,
    val name: String,
)
