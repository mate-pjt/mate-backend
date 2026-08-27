package kr.co.mate.mate_api.application.port.out.companyregistrationdispute

import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import java.time.OffsetDateTime
import java.util.UUID

/** 운영 판정을 중복 없이 저장하고 사건과 관련 회사를 함께 변경한다. */
fun interface CompanyRegistrationDisputeDecisionPersistencePort {
    fun decide(command: CompanyRegistrationDisputeDecisionPersistenceCommand): CompanyRegistrationDisputeDecisionPersistenceOutcome
}

data class CompanyRegistrationDisputeDecisionPersistenceCommand(
    val caseId: Long,
    val expectedRevision: Long,
    val idempotencyKey: UUID,
    val requestDigest: String,
    val decision: CompanyRegistrationDisputeDecision,
    val decisionReason: String,
    val userResponse: String,
    val actorPrincipal: String,
    val actorOperatorId: Long?,
    val decidedAt: OffsetDateTime,
)

sealed interface CompanyRegistrationDisputeDecisionPersistenceOutcome {
    data class Success(
        val caseId: Long,
        val reviewReason: CompanyRegistrationDisputeReviewReason,
        val decision: CompanyRegistrationDisputeDecision,
        val revision: Long,
        val status: CompanyMergeCaseStatus,
        val decidedAt: OffsetDateTime,
        val replayed: Boolean,
    ) : CompanyRegistrationDisputeDecisionPersistenceOutcome

    data object NotFound : CompanyRegistrationDisputeDecisionPersistenceOutcome

    data object RevisionConflict : CompanyRegistrationDisputeDecisionPersistenceOutcome

    data object StateConflict : CompanyRegistrationDisputeDecisionPersistenceOutcome

    data object IdempotencyConflict : CompanyRegistrationDisputeDecisionPersistenceOutcome
}
