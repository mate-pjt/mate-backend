package kr.co.mate.mate_api.adapter.input.web.companyregistration.response

import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyProfileResult
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** 번호와 문서 가입 화면이 재사용하는 회사 기본정보·시공능력·기업 인증 응답이다. */
data class SignupCompanyProfileResponse(
    val businessNumber: String,
    val businessNumberSource: String,
    val companyName: String?,
    val representativeName: String?,
    val representativeNameSource: String?,
    val openingDate: String?,
    val openingDateSource: String?,
    val baseAddress: String?,
    val detailAddress: String?,
    val telephoneNumber: String?,
    val companyInformationSource: String?,
    val companyInformationCheckedAt: OffsetDateTime?,
    val telephoneNumberSource: String?,
    val primaryIndustry: SignupCompanyPrimaryIndustryResponse?,
    val primaryIndustrySource: String?,
    val capability: SignupCompanyCapabilityResponse,
    val certifications: Map<String, SignupCompanyCertificationResponse>,
    val registeredIndustries: List<SignupRegisteredIndustryResponse> = emptyList(),
)

/** 가입 확인 화면에 표시하는 주력 업종 code와 이름이다. */
data class SignupCompanyPrimaryIndustryResponse(
    val code: String,
    val name: String,
)

/** 보고서에 평가연도 필드가 없으므로 assessmentYear는 근거가 생기기 전까지 null이다. */
data class SignupCompanyCapabilityResponse(
    val amountKrw: BigDecimal?,
    val assessmentYear: Int?,
    val representativeLicenseStatus: String,
    val source: String?,
    val sourceSnapshotDate: LocalDate?,
)

/** 기업 인증 한 종류의 확인 상태와 공개 보고서 근거일이다. */
data class SignupCompanyCertificationResponse(
    val status: String,
    val source: String?,
    val sourceSnapshotDate: LocalDate?,
)

/** application이 확정한 출처와 tri-state를 변경하지 않고 HTTP 값으로 옮긴다. */
fun SignupCompanyProfileResult.toResponse(): SignupCompanyProfileResponse =
    SignupCompanyProfileResponse(
        businessNumber = businessNumber,
        businessNumberSource = businessNumberSource.name,
        companyName = companyName,
        representativeName = representativeName,
        representativeNameSource = representativeNameSource?.name,
        openingDate = openingDate,
        openingDateSource = openingDateSource?.name,
        baseAddress = baseAddress,
        detailAddress = detailAddress,
        telephoneNumber = telephoneNumber,
        companyInformationSource = companyInformationSource?.name,
        companyInformationCheckedAt = companyInformationCheckedAt,
        telephoneNumberSource = telephoneNumberSource?.name,
        primaryIndustry = primaryIndustry?.let { SignupCompanyPrimaryIndustryResponse(it.code, it.name) },
        primaryIndustrySource = primaryIndustrySource?.name,
        registeredIndustries = registeredIndustries.map { SignupRegisteredIndustryResponse(it.industryId, it.code, it.name) },
        capability =
            SignupCompanyCapabilityResponse(
                amountKrw = capability.amountKrw,
                assessmentYear = capability.assessmentYear,
                representativeLicenseStatus = capability.representativeLicenseStatus.name,
                source = capability.source?.name,
                sourceSnapshotDate = capability.sourceSnapshotDate,
            ),
        certifications =
            certifications.mapKeys { (type, _) -> type.name }.mapValues { (_, certification) ->
                SignupCompanyCertificationResponse(
                    status = certification.status.name,
                    source = certification.source?.name,
                    sourceSnapshotDate = certification.sourceSnapshotDate,
                )
            },
    )

/** 가입 확인 시 선택할 수 있는 활성 업종이다. */
data class SignupRegisteredIndustryResponse(
    val industryId: Long,
    val code: String,
    val name: String,
)
