package kr.co.mate.mate_api.adapter.input.web.companysearch.response

import kr.co.mate.mate_api.application.port.input.companysearch.CompanySearchPageResult
import kr.co.mate.mate_api.application.port.input.companysearch.CompanySearchResult
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus

/** 회사 검색 page의 공개 HTTP 응답이다. */
data class CompanySearchPageResponse(
    val content: List<CompanySearchResponse>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
)

/** 검색 결과에서 구성원·직급·연락처를 제외한 회사 요약이다. */
data class CompanySearchResponse(
    val companyId: Long,
    val companyName: String,
    val businessNumber: String,
    val baseAddress: String?,
    val verificationStatus: CompanyVerificationStatus,
    val maskedRepresentativeName: String?,
)

/** application 검색 page를 HTTP 응답 모델로 변환한다. */
fun CompanySearchPageResult.toResponse(): CompanySearchPageResponse =
    CompanySearchPageResponse(content.map(CompanySearchResult::toResponse), page, size, totalElements, totalPages)

private fun CompanySearchResult.toResponse(): CompanySearchResponse =
    CompanySearchResponse(companyId, companyName, businessNumber, baseAddress, verificationStatus, maskedRepresentativeName)
