package kr.co.mate.mate_api.application.port.out.companysearch

import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus

/** 검증된 검색 조건으로 공개 회사 page와 신청 대상 회사 정보를 읽는다. */
interface CompanySearchQueryPort {
    /**
     * 회사명은 검색어와 등록명의 공백을 무시하고 전체 일치, 앞부분 일치, 부분 일치 순으로 정렬한다.
     * 같은 사업자번호의 활성 인증 회사(VERIFIED 또는 LEGACY)가 있으면 미인증 회사는 일반 가입 대상에서 제외한다.
     * @param query 정규화된 검색값과 page 범위
     * @return 동일한 가입 대상 조건으로 조회한 content와 totalElements, 일치 대상이 없으면 빈 page
     */
    fun findPage(query: CompanySearchPageQuery): CompanySearchPageReadModel

    /**
     * @param companyId 신청 준비 또는 회사 잠금 후 가입 확정 직전에 확인할 회사 ID
     * @return 일반 가입 가능한 회사, 삭제되었거나 같은 번호의 활성 인증 회사에 가려진 미인증 회사면 null
     */
    fun findActiveById(companyId: Long): CompanySearchRowReadModel?
}

/** 회사명 부분 검색과 사업자번호 정확 검색을 구분한 persistence query다. */
data class CompanySearchPageQuery(
    val value: String,
    val type: CompanySearchType,
    val page: Int,
    val size: Int,
) {
    val offset: Int = Math.multiplyExact(page, size)
}

enum class CompanySearchType {
    BUSINESS_NUMBER,
    COMPANY_NAME,
}

data class CompanySearchPageReadModel(
    val content: List<CompanySearchRowReadModel>,
    val totalElements: Long,
)

/** 회사 검색과 신청 준비 화면이 공유하는 공개 회사 저장값이다. */
data class CompanySearchRowReadModel(
    val companyId: Long,
    val companyName: String,
    val businessNumber: String,
    val baseAddress: String?,
    val verificationStatus: CompanyVerificationStatus,
    val maskedRepresentativeName: String? = null,
    /** 신청할 회사를 단건 조회할 때만 읽으며, 유효한 대표 업종이 없으면 null이다. */
    val primaryIndustryName: String? = null,
)
