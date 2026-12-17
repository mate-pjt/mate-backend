package kr.co.mate.mate_api.adapter.input.web.companyprofile.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyBasicProfileResult
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import java.time.LocalDate
import java.time.OffsetDateTime

/** 마이페이지 회사 기본 정보 조회의 공개 HTTP 응답이다. */
data class CompanyBasicProfileResponse(
    val companyId: Long,
    val companyName: String,
    val businessNumber: String,
    @field:Schema(nullable = true)
    val representativeName: String?,
    val verificationStatus: CompanyVerificationStatus,
    @field:Schema(nullable = true)
    val address: CompanyBasicProfileAddressResponse?,
    @field:Schema(nullable = true)
    val telephoneNumber: String?,
    @field:Schema(nullable = true)
    val establishedYear: Int?,
    @field:Schema(nullable = true, description = "사업자 개업일(yyyy-MM-dd). 모르면 null")
    val openingDate: LocalDate?,
    @field:Schema(nullable = true, description = "프로필 사진을 보여 줄 10분짜리 URL. 사진이 없으면 null")
    val profilePhotoUrl: String?,
    @field:Schema(nullable = true)
    val primaryIndustry: CompanyBasicProfilePrimaryIndustryResponse?,
    val primaryIndustries: List<CompanyBasicProfilePrimaryIndustryResponse>,
    val updatedAt: OffsetDateTime,
    @field:Schema(nullable = true, description = "등록 시 평가액 없이 답한 대표 면허 보유 여부. 별도 답변이 없으면 null")
    val registrationRepresentativeLicense: Boolean?,
) {
    override fun toString(): String = "CompanyBasicProfileResponse(companyId=$companyId, values=[REDACTED])"
}

/** 회사에 저장된 nullable 주소 세부 값이다. */
data class CompanyBasicProfileAddressResponse(
    val zipCode: String?,
    val baseAddress: String?,
    val detailAddress: String?,
)

/** canonical current 대표 상태가 선택한 주 업종이다. */
data class CompanyBasicProfilePrimaryIndustryResponse(
    val code: String,
    val name: String,
)

/** application 결과를 회사 기본 정보 HTTP 응답으로 변환한다. */
fun CompanyBasicProfileResult.toResponse(): CompanyBasicProfileResponse =
    CompanyBasicProfileResponse(
        companyId = companyId,
        companyName = companyName,
        businessNumber = businessNumber,
        representativeName = representativeName,
        verificationStatus = verificationStatus,
        address = address?.let { CompanyBasicProfileAddressResponse(it.zipCode, it.baseAddress, it.detailAddress) },
        telephoneNumber = telephoneNumber,
        establishedYear = establishedYear,
        openingDate = openingDate,
        profilePhotoUrl = profilePhotoUrl,
        primaryIndustry = primaryIndustry?.let { CompanyBasicProfilePrimaryIndustryResponse(it.code, it.name) },
        primaryIndustries = primaryIndustries.map { CompanyBasicProfilePrimaryIndustryResponse(it.code, it.name) },
        updatedAt = updatedAt,
        registrationRepresentativeLicense = registrationRepresentativeLicense,
    )
