package kr.co.mate.mate_api.adapter.input.web.companyregistrationdispute.response

import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListItemResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListResult
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import java.time.OffsetDateTime

/** 운영 심사 목록과 page metadata를 함께 반환하는 HTTP 응답이다. */
data class CompanyRegistrationDisputeListResponse(
    val items: List<CompanyRegistrationDisputeListItemResponse>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
    val hasNext: Boolean,
)

/** 민감한 문의·문서·구성원 정보를 제외한 사건 식별·진행 요약이다. */
data class CompanyRegistrationDisputeListItemResponse(
    val caseId: Long,
    val reviewReason: CompanyRegistrationDisputeReviewReason,
    val caseStatus: CompanyMergeCaseStatus,
    val businessNumber: String,
    val verifiedCompany: CompanyRegistrationDisputeCompanyResponse,
    val sourceCompany: CompanyRegistrationDisputeCompanyResponse,
    val revision: Long,
    val actionRequiredAt: OffsetDateTime?,
    val latestDecision: CompanyRegistrationDisputeDecision?,
    val decidedAt: OffsetDateTime?,
)

/** 목록에서 양쪽 회사를 구분할 최소 식별 정보다. */
data class CompanyRegistrationDisputeCompanyResponse(
    val id: Long,
    val name: String,
)

/** application 결과를 민감한 상세 필드가 없는 목록 응답으로 변환한다. */
fun CompanyRegistrationDisputeListResult.toResponse() =
    CompanyRegistrationDisputeListResponse(
        items.map(CompanyRegistrationDisputeListItemResult::toResponse),
        page,
        size,
        totalElements,
        totalPages,
        hasNext,
    )

private fun CompanyRegistrationDisputeListItemResult.toResponse() =
    CompanyRegistrationDisputeListItemResponse(
        caseId,
        reviewReason,
        caseStatus,
        businessNumber,
        CompanyRegistrationDisputeCompanyResponse(verifiedCompany.id, verifiedCompany.name),
        CompanyRegistrationDisputeCompanyResponse(sourceCompany.id, sourceCompany.name),
        revision,
        actionRequiredAt,
        latestDecision,
        decidedAt,
    )
