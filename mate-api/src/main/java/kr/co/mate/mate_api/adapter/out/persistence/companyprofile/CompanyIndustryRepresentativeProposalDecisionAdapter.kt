package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryRepresentativeAcceptPreparation
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryRepresentativeProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposal
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposalItem
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeCurrent
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_STEPS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** authoritative representative state를 변경하며 legacy company_industries.is_primary는 읽기만 한다. */
@Repository
class CompanyIndustryRepresentativeProposalDecisionAdapter(
    private val dsl: DSLContext,
) : CompanyIndustryRepresentativeProposalDecisionPort {
    override fun lockCurrent(companyId: Long): CompanyIndustryRepresentativeCurrent {
        val state =
            dsl
                .selectFrom(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
                .where(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID.eq(companyId))
                .forUpdate()
                .fetchOne() ?: persistenceError()
        val selectedMembershipId = state.selectedCompanyIndustryId
        val selectedIndustryId =
            selectedMembershipId?.let {
                dsl
                    .select(COMPANY_INDUSTRIES.INDUSTRY_ID)
                    .from(COMPANY_INDUSTRIES)
                    .where(COMPANY_INDUSTRIES.ID.eq(it))
                    .and(COMPANY_INDUSTRIES.COMPANY_ID.eq(companyId))
                    .fetchOne(COMPANY_INDUSTRIES.INDUSTRY_ID) ?: persistenceError()
            }
        return CompanyIndustryRepresentativeCurrent(
            status = enumValue(state.representativeStatus),
            selectedCompanyIndustryId = selectedMembershipId,
            selectedIndustryId = selectedIndustryId,
            version = state.version ?: persistenceError(),
        )
    }

    override fun prepare(
        proposal: LockedCompanyProfileProposal,
        item: LockedCompanyProfileProposalItem,
        current: CompanyIndustryRepresentativeCurrent,
    ): CompanyIndustryRepresentativeAcceptPreparation {
        if (proposal.sourceType != NARA_SOURCE) persistenceError()
        val runId = proposal.sourceRunId ?: persistenceError()
        val stepId = proposal.sourceStepId ?: persistenceError()
        verifyRunCompany(runId, stepId, proposal.companyId)
        val afterStatus = item.afterRepresentativeStatus ?: persistenceError()
        val afterIndustryId = item.afterRepresentativeIndustryId
        val evidence = verifyEvidence(item, runId, stepId, afterStatus, afterIndustryId)
        if (current.version != item.expectedTargetVersion) return CompanyIndustryRepresentativeAcceptPreparation.TargetConflict
        return CompanyIndustryRepresentativeAcceptPreparation.Ready(
            itemId = item.id,
            companyId = proposal.companyId,
            before = current,
            afterStatus = afterStatus,
            afterCompanyIndustryId = null,
            afterIndustryId = afterIndustryId,
            resultingVersion = current.version + 1L,
            sourceRunId = runId,
            sourceStepId = stepId,
            sourceObservationId = item.sourceIndustryObservationId,
            observedAt = evidence,
        )
    }

    override fun apply(
        preparation: CompanyIndustryRepresentativeAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val selectedMembershipId =
            if (preparation.afterStatus == CompanyIndustryRepresentativeStatus.SELECTED) {
                dsl
                    .select(COMPANY_INDUSTRIES.ID)
                    .from(COMPANY_INDUSTRIES)
                    .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(preparation.companyId))
                    .and(COMPANY_INDUSTRIES.INDUSTRY_ID.eq(preparation.afterIndustryId))
                    .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
                    .fetchOne(COMPANY_INDUSTRIES.ID) ?: persistenceError()
            } else {
                null
            }
        closeHistory(preparation.companyId, now)
        val updated =
            dsl
                .update(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.REPRESENTATIVE_STATUS, preparation.afterStatus.name)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SELECTED_COMPANY_INDUSTRY_ID, selectedMembershipId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VERSION, preparation.resultingVersion)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VALUE_SOURCE, ACCEPTED_EXTERNAL)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SOURCE_RUN_ID, preparation.sourceRunId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SOURCE_STEP_ID, preparation.sourceStepId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SOURCE_OBSERVATION_ID, preparation.sourceObservationId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.CONFIRMED_AT, now)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.UPDATED_AT, now)
                .where(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID.eq(preparation.companyId))
                .execute()
        if (updated != 1) persistenceError()
        appendHistory(preparation, selectedMembershipId, accountId, now)
        appendProvenance(preparation, now)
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

    private fun verifyEvidence(
        item: LockedCompanyProfileProposalItem,
        runId: java.util.UUID,
        stepId: java.util.UUID,
        status: CompanyIndustryRepresentativeStatus,
        industryId: Long?,
    ): OffsetDateTime {
        if (status == CompanyIndustryRepresentativeStatus.NONE) {
            if (industryId != null || item.sourceIndustryObservationId != null) persistenceError()
            return dsl
                .select(COMPANY_PROFILE_ENRICHMENT_STEPS.COMPLETED_AT)
                .from(COMPANY_PROFILE_ENRICHMENT_STEPS)
                .where(COMPANY_PROFILE_ENRICHMENT_STEPS.ID.eq(stepId))
                .and(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.eq(runId))
                .fetchOne(COMPANY_PROFILE_ENRICHMENT_STEPS.COMPLETED_AT) ?: persistenceError()
        }
        if (status != CompanyIndustryRepresentativeStatus.SELECTED || industryId == null) persistenceError()
        val observationId = item.sourceIndustryObservationId ?: persistenceError()
        return dsl
            .select(COMPANY_INDUSTRY_OBSERVATIONS.OBSERVED_AT)
            .from(COMPANY_INDUSTRY_OBSERVATIONS)
            .where(COMPANY_INDUSTRY_OBSERVATIONS.ID.eq(observationId))
            .and(COMPANY_INDUSTRY_OBSERVATIONS.RUN_ID.eq(runId))
            .and(COMPANY_INDUSTRY_OBSERVATIONS.STEP_ID.eq(stepId))
            .and(COMPANY_INDUSTRY_OBSERVATIONS.MATCHED_INDUSTRY_ID.eq(industryId))
            .and(COMPANY_INDUSTRY_OBSERVATIONS.REPRESENTATIVE.isTrue)
            .fetchOne(COMPANY_INDUSTRY_OBSERVATIONS.OBSERVED_AT) ?: persistenceError()
    }

    private fun closeHistory(
        companyId: Long,
        now: OffsetDateTime,
    ) {
        val updated =
            dsl
                .update(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALID_TO, now)
                .where(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.COMPANY_ID.eq(companyId))
                .and(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALID_TO.isNull)
                .execute()
        if (updated != 1) persistenceError()
    }

    private fun appendHistory(
        value: CompanyIndustryRepresentativeAcceptPreparation.Ready,
        selectedMembershipId: Long?,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        dsl
            .insertInto(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.COMPANY_ID, value.companyId)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.ACTION, "UPDATE")
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.BEFORE_STATUS, value.before.status.name)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.AFTER_STATUS, value.afterStatus.name)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.BEFORE_SELECTED_COMPANY_INDUSTRY_ID, value.before.selectedCompanyIndustryId)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.AFTER_SELECTED_COMPANY_INDUSTRY_ID, selectedMembershipId)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.RESULTING_VERSION, value.resultingVersion)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALUE_SOURCE, ACCEPTED_EXTERNAL)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.SOURCE_RUN_ID, value.sourceRunId)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.SOURCE_STEP_ID, value.sourceStepId)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.SOURCE_OBSERVATION_ID, value.sourceObservationId)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.CONFIRMED_BY_ACCOUNT_ID, accountId)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALID_FROM, now)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.CREATED_AT, now)
            .execute()
    }

    private fun appendProvenance(
        value: CompanyIndustryRepresentativeAcceptPreparation.Ready,
        now: OffsetDateTime,
    ) {
        dsl
            .insertInto(COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES.COMPANY_ID, value.companyId)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES.SOURCE_RUN_ID, value.sourceRunId)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES.SOURCE_STEP_ID, value.sourceStepId)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES.SELECTED_SOURCE_OBSERVATION_ID, value.sourceObservationId)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES.OBSERVED_AT, value.observedAt)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES.CREATED_AT, now)
            .execute()
    }

    private fun persistenceError(): Nothing =
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "industry representative proposal 상태가 올바르지 않습니다.")

    private inline fun <reified T : Enum<T>> enumValue(value: String?): T =
        runCatching { enumValueOf<T>(value ?: persistenceError()) }.getOrElse { persistenceError() }

    private companion object {
        const val NARA_SOURCE = "NARA_REGISTERED_INDUSTRIES"
        const val ACCEPTED_EXTERNAL = "ADMIN_ACCEPTED_EXTERNAL"
    }
}
