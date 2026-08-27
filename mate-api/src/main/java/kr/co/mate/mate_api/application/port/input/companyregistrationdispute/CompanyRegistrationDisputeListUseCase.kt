package kr.co.mate.mate_api.application.port.input.companyregistrationdispute

import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import java.time.OffsetDateTime

/** 운영자가 처리할 사건과 완료 판정 사건을 조회하는 진입점이다. */
fun interface CompanyRegistrationDisputeListUseCase {
    /** 요청한 범위와 심사 사유에 맞는 페이지를 반환한다. */
    fun find(query: CompanyRegistrationDisputeListQuery): CompanyRegistrationDisputeListResult
}

/** 현재 처리 대기열과 종결된 판정 이력을 구분한다. */
enum class CompanyRegistrationDisputeListScope {
    ACTION_REQUIRED,
    COMPLETED,
}

/** 운영 심사 목록의 필터와 0부터 시작하는 page 조건이다. */
data class CompanyRegistrationDisputeListQuery(
    val scope: CompanyRegistrationDisputeListScope = CompanyRegistrationDisputeListScope.ACTION_REQUIRED,
    val reviewReason: CompanyRegistrationDisputeReviewReason? = null,
    val page: Int = DEFAULT_PAGE,
    val size: Int = DEFAULT_SIZE,
) {
    companion object {
        const val DEFAULT_PAGE = 0
        const val DEFAULT_SIZE = 20
        const val MAX_SIZE = 100
    }
}

/** 조회된 사건과 page metadata를 application 경계로 반환한다. */
data class CompanyRegistrationDisputeListResult(
    val items: List<CompanyRegistrationDisputeListItemResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
) {
    val totalPages: Int = if (totalElements == 0L) 0 else ((totalElements - 1L) / size + 1L).toInt()
    val hasNext: Boolean = page.toLong() + 1L < totalPages.toLong()
}

/** 사건의 현재 상태와 해당 scope에서 필요한 시각·판정 요약이다. */
data class CompanyRegistrationDisputeListItemResult(
    val caseId: Long,
    val reviewReason: CompanyRegistrationDisputeReviewReason,
    val caseStatus: CompanyMergeCaseStatus,
    val businessNumber: String,
    val verifiedCompany: CompanyRegistrationDisputeCompanyResult,
    val sourceCompany: CompanyRegistrationDisputeCompanyResult,
    val revision: Long,
    val actionRequiredAt: OffsetDateTime?,
    val latestDecision: CompanyRegistrationDisputeDecision?,
    val decidedAt: OffsetDateTime?,
)

/** 목록에 표시할 회사의 최소 식별 정보다. */
data class CompanyRegistrationDisputeCompanyResult(
    val id: Long,
    val name: String,
)
