package kr.co.mate.mate_api.application.port.input.companyprofile

import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import java.time.LocalDate
import java.time.OffsetDateTime

/** 회사 구성원이 저장된 회사 기본 정보와 현재 주 업종을 조회하는 입력 경계다. */
fun interface GetCompanyBasicProfileUseCase {
    /** 조회 권한을 확인한 뒤 외부 재수집 없이 현재 저장값을 반환한다. */
    fun get(command: GetCompanyBasicProfileCommand): CompanyBasicProfileResult
}

/** 회사 기본 정보 조회에 필요한 인증 계정과 대상 회사다. */
data class GetCompanyBasicProfileCommand(
    val accountId: Long,
    val companyId: Long,
)

/** 마이페이지에 공개할 저장된 회사 기본 정보다. */
data class CompanyBasicProfileResult(
    val companyId: Long,
    val companyName: String,
    val businessNumber: String,
    val representativeName: String?,
    val verificationStatus: CompanyVerificationStatus,
    val address: CompanyBasicProfileAddressResult?,
    val telephoneNumber: String?,
    val establishedYear: Int?,
    /** 사업자 개업일. 증명서 확인이나 직접 편집으로 저장된 값이며 모르면 null이다. */
    val openingDate: LocalDate?,
    /** 프로필 사진을 보여 줄 10분짜리 GET URL. 사진이 없으면 null이다. */
    val profilePhotoUrl: String?,
    val primaryIndustry: CompanyBasicProfilePrimaryIndustryResult?,
    val primaryIndustries: List<CompanyBasicProfilePrimaryIndustryResult>,
    val updatedAt: OffsetDateTime,
    /** 등록 시 평가액 없이 별도로 답한 대표 면허 보유 여부다. */
    val registrationRepresentativeLicense: Boolean? = null,
) {
    override fun toString(): String = "CompanyBasicProfileResult(companyId=$companyId, values=[REDACTED])"
}

/** 저장된 주소 값이 하나라도 있을 때 반환하는 회사 주소다. */
data class CompanyBasicProfileAddressResult(
    val zipCode: String?,
    val baseAddress: String?,
    val detailAddress: String?,
)

/** 현재 사용 중인 주력업종의 공개 식별값이다. */
data class CompanyBasicProfilePrimaryIndustryResult(
    val code: String,
    val name: String,
)
