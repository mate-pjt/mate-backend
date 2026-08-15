package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryMembershipAcceptPreparation
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryMembershipProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposal
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposalItem
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_STEPS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** NARA membership ACCEPT를 current/history/provenance에 적용하고 is_primary는 변경하지 않는다. */
@Repository
class CompanyIndustryMembershipProposalDecisionAdapter(
    private val dsl: DSLContext,
    private val auditWriter: CompanyIndustryMembershipProposalAuditWriter,
) : CompanyIndustryMembershipProposalDecisionPort {
    override fun lockActiveIndustryIds(companyId: Long): Set<Long> {
        val rows =
            dsl
                .select(COMPANY_INDUSTRIES.INDUSTRY_ID)
                .from(COMPANY_INDUSTRIES)
                .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(companyId))
                .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
                .orderBy(COMPANY_INDUSTRIES.ID)
                .limit(MAX_MEMBERSHIPS + 1)
                .forUpdate()
                .fetch(COMPANY_INDUSTRIES.INDUSTRY_ID)
        if (rows.size > MAX_MEMBERSHIPS) persistenceError()
        return rows.map(::required).toSet()
    }

    override fun prepare(
        proposal: LockedCompanyProfileProposal,
        item: LockedCompanyProfileProposalItem,
    ): CompanyIndustryMembershipAcceptPreparation {
        if (proposal.sourceType != NARA_SOURCE) persistenceError()
        val runId = proposal.sourceRunId ?: persistenceError()
        val stepId = proposal.sourceStepId ?: persistenceError()
        val industryId = item.industryId ?: persistenceError()
        verifyRunCompany(runId, stepId, proposal.companyId)
        val observation = verifyObservation(item, runId, stepId, industryId)
        val current = lockActive(proposal.companyId, industryId)
        val currentVersion = current?.get(COMPANY_INDUSTRIES.VERSION) ?: 0L
        val targetMatches =
            currentVersion == item.expectedTargetVersion &&
                (
                    (item.action == CompanyProfileChangeAction.ADD && current == null) ||
                        (item.action == CompanyProfileChangeAction.REMOVE && current != null)
                )
        if (!targetMatches) return CompanyIndustryMembershipAcceptPreparation.TargetConflict
        return CompanyIndustryMembershipAcceptPreparation.Ready(
            itemId = item.id,
            action = item.action,
            companyId = proposal.companyId,
            membershipId = current?.get(COMPANY_INDUSTRIES.ID),
            industryId = industryId,
            beforePrimary = current?.get(COMPANY_INDUSTRIES.IS_PRIMARY) ?: false,
            resultingVersion = item.expectedTargetVersion + 1L,
            sourceRunId = runId,
            sourceStepId = stepId,
            sourceObservationId = item.sourceIndustryObservationId,
            observedAt = observation?.get(COMPANY_INDUSTRY_OBSERVATIONS.OBSERVED_AT),
        )
    }

    override fun apply(
        preparation: CompanyIndustryMembershipAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        if (preparation.action ==
            CompanyProfileChangeAction.ADD
        ) {
            insert(preparation, accountId, now)
        } else {
            remove(preparation, accountId, now)
        }
    }

    private fun verifyRunCompany(
        runId: java.util.UUID,
        stepId: java.util.UUID,
        companyId: Long,
    ) {
        val found =
            dsl
                .selectOne()
                .from(COMPANY_PROFILE_ENRICHMENT_RUNS)
                .join(COMPANY_PROFILE_ENRICHMENT_STEPS)
                .on(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.eq(COMPANY_PROFILE_ENRICHMENT_RUNS.ID))
                .where(COMPANY_PROFILE_ENRICHMENT_RUNS.ID.eq(runId))
                .and(COMPANY_PROFILE_ENRICHMENT_RUNS.COMPANY_ID.eq(companyId))
                .and(COMPANY_PROFILE_ENRICHMENT_STEPS.ID.eq(stepId))
                .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE.eq("NARA_REGISTERED_INDUSTRIES"))
                .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS.eq("SUCCESS"))
                .fetchOne() != null
        if (!found) persistenceError()
    }

    private fun verifyObservation(
        item: LockedCompanyProfileProposalItem,
        runId: java.util.UUID,
        stepId: java.util.UUID,
        industryId: Long,
    ): Record? {
        if (item.action == CompanyProfileChangeAction.REMOVE) {
            if (item.sourceIndustryObservationId != null) persistenceError()
            return null
        }
        val observationId = item.sourceIndustryObservationId ?: persistenceError()
        return dsl
            .selectFrom(COMPANY_INDUSTRY_OBSERVATIONS)
            .where(COMPANY_INDUSTRY_OBSERVATIONS.ID.eq(observationId))
            .and(COMPANY_INDUSTRY_OBSERVATIONS.RUN_ID.eq(runId))
            .and(COMPANY_INDUSTRY_OBSERVATIONS.STEP_ID.eq(stepId))
            .and(COMPANY_INDUSTRY_OBSERVATIONS.MATCHED_INDUSTRY_ID.eq(industryId))
            .and(COMPANY_INDUSTRY_OBSERVATIONS.RESOLUTION_STATUS.eq("RESOLVED"))
            .fetchOne() ?: persistenceError()
    }

    private fun lockActive(
        companyId: Long,
        industryId: Long,
    ): Record? =
        dsl
            .selectFrom(COMPANY_INDUSTRIES)
            .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(companyId))
            .and(COMPANY_INDUSTRIES.INDUSTRY_ID.eq(industryId))
            .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne()

    private fun insert(
        value: CompanyIndustryMembershipAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val membershipId =
            required(
                dsl
                    .insertInto(COMPANY_INDUSTRIES)
                    .set(COMPANY_INDUSTRIES.COMPANY_ID, value.companyId)
                    .set(COMPANY_INDUSTRIES.INDUSTRY_ID, value.industryId)
                    .set(COMPANY_INDUSTRIES.IS_PRIMARY, false)
                    .set(COMPANY_INDUSTRIES.VALUE_SOURCE, ACCEPTED_EXTERNAL)
                    .set(COMPANY_INDUSTRIES.CONFIRMED_BY_ACCOUNT_ID, accountId)
                    .set(COMPANY_INDUSTRIES.CONFIRMED_AT, now)
                    .set(COMPANY_INDUSTRIES.VERSION, value.resultingVersion)
                    .set(COMPANY_INDUSTRIES.SOURCE_RUN_ID, value.sourceRunId)
                    .set(COMPANY_INDUSTRIES.SOURCE_STEP_ID, value.sourceStepId)
                    .set(COMPANY_INDUSTRIES.SOURCE_OBSERVATION_ID, value.sourceObservationId)
                    .set(COMPANY_INDUSTRIES.CREATED_AT, now)
                    .set(COMPANY_INDUSTRIES.UPDATED_AT, now)
                    .returningResult(COMPANY_INDUSTRIES.ID)
                    .fetchOne(COMPANY_INDUSTRIES.ID),
            )
        auditWriter.appendAdd(value, membershipId, accountId, now)
    }

    private fun remove(
        value: CompanyIndustryMembershipAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val membershipId = required(value.membershipId)
        auditWriter.closeHistory(membershipId, now)
        val updated =
            dsl
                .update(COMPANY_INDUSTRIES)
                .set(COMPANY_INDUSTRIES.VALUE_SOURCE, ACCEPTED_EXTERNAL)
                .set(COMPANY_INDUSTRIES.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_INDUSTRIES.CONFIRMED_AT, now)
                .set(COMPANY_INDUSTRIES.VERSION, value.resultingVersion)
                .set(COMPANY_INDUSTRIES.SOURCE_RUN_ID, value.sourceRunId)
                .set(COMPANY_INDUSTRIES.SOURCE_STEP_ID, value.sourceStepId)
                .setNull(COMPANY_INDUSTRIES.SOURCE_OBSERVATION_ID)
                .set(COMPANY_INDUSTRIES.DELETED_AT, now)
                .set(COMPANY_INDUSTRIES.UPDATED_AT, now)
                .where(COMPANY_INDUSTRIES.ID.eq(membershipId))
                .execute()
        if (updated != 1) persistenceError()
        auditWriter.appendRemove(value, membershipId, accountId, now)
    }

    private fun <T : Any> required(value: T?): T = value ?: persistenceError()

    private fun persistenceError(): Nothing =
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "industry membership proposal 상태가 올바르지 않습니다.")

    private companion object {
        const val NARA_SOURCE = "NARA_REGISTERED_INDUSTRIES"
        const val ACCEPTED_EXTERNAL = "ADMIN_ACCEPTED_EXTERNAL"
        const val MAX_MEMBERSHIPS = 2000
    }
}
