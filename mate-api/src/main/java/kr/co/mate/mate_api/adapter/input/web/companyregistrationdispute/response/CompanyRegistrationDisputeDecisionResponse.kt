package kr.co.mate.mate_api.adapter.input.web.companyregistrationdispute.response

import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDecisionExecutionResult
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import java.time.OffsetDateTime

/** 저장된 운영 판정과 변경된 사건 상태를 반환한다. */
data class CompanyRegistrationDisputeDecisionResponse(
    val caseId: Long,
    val reviewReason: CompanyRegistrationDisputeReviewReason,
    val decision: CompanyRegistrationDisputeDecision,
    val revision: Long,
    val status: CompanyMergeCaseStatus,
    val decidedAt: OffsetDateTime,
    val replayed: Boolean,
)

fun CompanyRegistrationDisputeDecisionExecutionResult.toResponse() =
    CompanyRegistrationDisputeDecisionResponse(
        caseId,
        reviewReason,
        decision,
        revision,
        status,
        decidedAt,
        replayed,
    )
