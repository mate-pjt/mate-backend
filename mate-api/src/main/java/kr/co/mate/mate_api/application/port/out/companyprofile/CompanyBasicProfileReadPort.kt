package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import java.time.LocalDate
import java.time.OffsetDateTime

/** 저장된 회사 기본 정보와 현재 주력업종 목록을 읽는 persistence 경계다. */
fun interface CompanyBasicProfileReadPort {
    /** 삭제되지 않은 회사 한 건을 안정적인 application read model로 반환한다. */
    fun findActive(companyId: Long): CompanyBasicProfileReadModel?
}

/** jOOQ 타입을 노출하지 않고 회사 기본 정보 조회에 필요한 저장값만 전달한다. */
data class CompanyBasicProfileReadModel(
    val companyId: Long,
    val companyName: String,
    val businessNumber: String,
    val representativeName: String?,
    val verificationStatus: CompanyVerificationStatus,
    val zipCode: String?,
    val baseAddress: String?,
    val detailAddress: String?,
    val telephoneNumber: String?,
    val establishedYear: Int?,
    val openingDate: LocalDate?,
    /** 프로필 사진의 저장소 key(`companies.logo_url`). 사진이 없으면 null이다. */
    val profilePhotoKey: String?,
    val primaryIndustry: CompanyBasicProfilePrimaryIndustryReadModel?,
    val primaryIndustries: List<CompanyBasicProfilePrimaryIndustryReadModel>,
    val updatedAt: OffsetDateTime,
    /** 등록 시 평가액 없이 별도로 답한 대표 면허 보유 여부다. */
    val registrationRepresentativeLicense: Boolean? = null,
) {
    override fun toString(): String = "CompanyBasicProfileReadModel(companyId=$companyId, values=[REDACTED])"
}

/** 현재 사용 중인 주력업종의 코드와 이름이다. */
data class CompanyBasicProfilePrimaryIndustryReadModel(
    val code: String,
    val name: String,
)
