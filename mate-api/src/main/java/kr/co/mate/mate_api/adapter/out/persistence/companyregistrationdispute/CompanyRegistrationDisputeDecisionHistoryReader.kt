package kr.co.mate.mate_api.adapter.out.persistence.companyregistrationdispute

import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.BoundedCompanyRegistrationDisputeDecisions
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionReadModel
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_REGISTRATION_DISPUTE_DECISIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Component

/** 같은 case의 최신 운영 판정만 시간 역순으로 제한해 반환한다. */
@Component
internal class CompanyRegistrationDisputeDecisionHistoryReader(
    private val dsl: DSLContext,
) {
    fun find(
        caseId: Long,
        limit: Int,
    ): BoundedCompanyRegistrationDisputeDecisions {
        val rows =
            dsl
                .selectFrom(COMPANY_REGISTRATION_DISPUTE_DECISIONS)
                .where(COMPANY_REGISTRATION_DISPUTE_DECISIONS.CASE_ID.eq(caseId))
                .orderBy(COMPANY_REGISTRATION_DISPUTE_DECISIONS.DECIDED_AT.desc(), COMPANY_REGISTRATION_DISPUTE_DECISIONS.ID.desc())
                .limit(limit + 1)
                .fetch()
        return BoundedCompanyRegistrationDisputeDecisions(
            rows.take(limit).map { row ->
                CompanyRegistrationDisputeDecisionReadModel(
                    requireNotNull(row.id),
                    CompanyRegistrationDisputeReviewReason.valueOf(requireNotNull(row.reviewReason)),
                    CompanyRegistrationDisputeDecision.valueOf(requireNotNull(row.decision)),
                    requireNotNull(row.expectedRevision),
                    requireNotNull(row.resultRevision),
                    requireNotNull(row.actorPrincipal),
                    row.actorOperatorId,
                    requireNotNull(row.decisionReason),
                    requireNotNull(row.userResponse),
                    requireNotNull(row.decidedAt),
                )
            },
            rows.size > limit,
        )
    }
}
