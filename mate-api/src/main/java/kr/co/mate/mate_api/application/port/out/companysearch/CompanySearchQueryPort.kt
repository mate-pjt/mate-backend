package kr.co.mate.mate_api.application.port.out.companysearch

import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus

/** 검증된 검색 조건으로 공개 회사 page와 신청 대상 회사 정보를 읽는다. */
interface CompanySearchQueryPort {
    fun findPage(query: CompanySearchPageQuery): CompanySearchPageReadModel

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
)
