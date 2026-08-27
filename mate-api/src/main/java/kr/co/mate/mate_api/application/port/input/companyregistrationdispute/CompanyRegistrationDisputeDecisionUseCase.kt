package kr.co.mate.mate_api.application.port.input.companyregistrationdispute

import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import java.time.OffsetDateTime
import java.util.UUID

/** 운영자가 한 분쟁 사건의 기준 상태를 판정한다. */
fun interface CompanyRegistrationDisputeDecisionUseCase {
    fun decide(command: CompanyRegistrationDisputeDecisionCommand): CompanyRegistrationDisputeDecisionExecutionResult
}

data class CompanyRegistrationDisputeDecisionCommand(
    val caseId: Long,
    val expectedRevision: Long,
    val idempotencyKey: UUID,
    val decision: CompanyRegistrationDisputeDecision,
    val decisionReason: String,
    val userResponse: String,
    val actorPrincipal: String,
    val actorOperatorId: Long?,
)

data class CompanyRegistrationDisputeDecisionExecutionResult(
    val caseId: Long,
    val reviewReason: CompanyRegistrationDisputeReviewReason,
    val decision: CompanyRegistrationDisputeDecision,
    val revision: Long,
    val status: CompanyMergeCaseStatus,
    val decidedAt: OffsetDateTime,
    val replayed: Boolean,
)
