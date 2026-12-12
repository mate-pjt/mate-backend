package kr.co.mate.mate_api.application.port.input.companysearch

import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus

/** 가입 사용자가 공개 가능한 회사 정보만 이름 또는 사업자번호로 찾는 입력 경계다. */
fun interface CompanySearchUseCase {
    fun search(query: CompanySearchQuery): CompanySearchPageResult
}

/** 검증 전 검색어와 page 요청을 application service에 전달한다. */
data class CompanySearchQuery(
    val query: String,
    val page: Int,
    val size: Int,
)

/** 회사 검색 한 행에 외부로 공개할 수 있는 값만 담는다. */
data class CompanySearchResult(
    val companyId: Long,
    val companyName: String,
    val businessNumber: String,
    val baseAddress: String?,
    val verificationStatus: CompanyVerificationStatus,
    val maskedRepresentativeName: String?,
)

/** 안정 정렬된 회사 검색 page와 전체 건수다. */
data class CompanySearchPageResult(
    val content: List<CompanySearchResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
) {
    val totalPages: Int = if (totalElements == 0L) 0 else ((totalElements - 1L) / size + 1L).toInt()
}
