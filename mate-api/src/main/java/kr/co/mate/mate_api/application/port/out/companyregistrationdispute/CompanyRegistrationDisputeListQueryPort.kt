package kr.co.mate.mate_api.application.port.out.companyregistrationdispute

import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListScope
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import java.time.OffsetDateTime

/** 운영 심사 목록의 요청한 페이지와 전체 건수를 데이터베이스에서 조회한다. */
fun interface CompanyRegistrationDisputeListQueryPort {
    /** 같은 기준 시각과 필터를 count와 page 조회에 적용한다. */
    fun findPage(query: CompanyRegistrationDisputePageQuery): CompanyRegistrationDisputePageReadModel
}

/** 목록 범위, 심사 사유, 페이지, 고정된 조회 기준 시각을 전달한다. */
data class CompanyRegistrationDisputePageQuery(
    val scope: CompanyRegistrationDisputeListScope,
    val reviewReason: CompanyRegistrationDisputeReviewReason?,
    val page: Int,
    val size: Int,
    val asOf: OffsetDateTime,
) {
    val offset: Int = page * size
}

/** 조회한 목록 항목과 전체 건수를 반환한다. */
data class CompanyRegistrationDisputePageReadModel(
    val items: List<CompanyRegistrationDisputeListItemReadModel>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
)

/** 문의, 문서, 구성원 정보를 포함하지 않는 운영 목록 항목이다. */
data class CompanyRegistrationDisputeListItemReadModel(
    val caseId: Long,
    val reviewReason: CompanyRegistrationDisputeReviewReason,
    val caseStatus: CompanyMergeCaseStatus,
    val businessNumber: String,
    val verifiedCompanyId: Long,
    val verifiedCompanyName: String,
    val sourceCompanyId: Long,
    val sourceCompanyName: String,
    val revision: Long,
    val actionRequiredAt: OffsetDateTime?,
    val latestDecision: CompanyRegistrationDisputeDecision?,
    val decidedAt: OffsetDateTime?,
)
