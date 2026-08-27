package kr.co.mate.mate_api.domain.companyregistrationdispute

import java.time.OffsetDateTime

/** 현재 운영 심사 사유에서 허용되는 최소 판정과 재검토 기한만 결정한다. */
class CompanyRegistrationDisputeDecisionPolicy {
    fun allows(
        reviewReason: CompanyRegistrationDisputeReviewReason,
        decision: CompanyRegistrationDisputeDecision,
    ): Boolean =
        decision != CompanyRegistrationDisputeDecision.CANCEL_VERIFICATION_AND_RESTORE_SOURCE ||
            reviewReason == CompanyRegistrationDisputeReviewReason.APPEAL_SUBMITTED

    fun nextDecisionDueAt(decidedAt: OffsetDateTime): OffsetDateTime = decidedAt.plusDays(7)
}
