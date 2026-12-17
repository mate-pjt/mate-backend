package kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion

import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyIndustryObservationPersistenceAdapter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyIndustryRepresentativePersistenceAdapter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.LockedSignupProfileRun
import kr.co.mate.mate_api.application.port.out.companyprofile.AddCompanyIndustryRepresentativeProvenanceCommand
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryObservation
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativePolicy
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import kr.co.mate.mate_api.domain.companyprofile.industry.SignupSourceBackedIndustryPromotionPolicy
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_PROJECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_PROVENANCES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.util.UUID

/** Onboarding primary를 보존하면서 resolved active NARA 업종만 초기 membership으로 승격한다. */
@Component
class SignupIndustryPromotionWriter(
    private val observationAdapter: CompanyIndustryObservationPersistenceAdapter,
    private val representativeAdapter: CompanyIndustryRepresentativePersistenceAdapter,
) {
    /** 사용자 선택 없이 NARA가 뒷받침한 활성 업종만 옮기고, 대표 표시는 source가 한 건으로 확정한 경우에만 반영한다. */
    fun promoteSourceBacked(
        tx: DSLContext,
        run: LockedSignupProfileRun,
        companyId: Long,
        now: OffsetDateTime,
    ) {
        val naraStep = run.step(CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES)
        if (naraStep.status != CompanyProfileEnrichmentStepStatus.SUCCESS) return

        val observations = observationAdapter.findSuccessfulRun(tx, run.id)
        if (observations.isEmpty()) persistenceError("성공한 가입 NARA step에 업종 관측이 없습니다.")
        val activeTargetIds = tx.loadActiveIndustryIds(observations.mapNotNull { it.candidate.matchedIndustryId })
        val plan = SignupSourceBackedIndustryPromotionPolicy.plan(observations, activeTargetIds)
        val membershipByIndustry = mutableMapOf<Long, Long>()

        plan.memberships.forEach { planned ->
            val sources = observations.filter { it.candidate.matchedIndustryId == planned.industryId }
            val membershipId =
                insertAutomatic(
                    tx = tx,
                    runId = run.id,
                    stepId = naraStep.id,
                    observationId = planned.source.id,
                    companyId = companyId,
                    industryId = planned.industryId,
                    primary = planned.primary,
                    now = now,
                )
            membershipByIndustry[planned.industryId] = membershipId
            sources.forEach { source ->
                insertProvenance(tx, membershipId, companyId, run.id, naraStep.id, source, now)
            }
        }

        representativeAdapter.initializeFromSignupSource(
            tx = tx,
            companyId = companyId,
            runId = run.id,
            stepId = naraStep.id,
            candidate = plan.representative,
            selectedMembershipId = plan.representative.selectedIndustryId?.let(membershipByIndustry::get),
            now = now,
        )
        insertProjectionCursor(tx, companyId, run.id, naraStep.id, observations.first().observedAt, now)
    }

    /** 전체 업종을 직접 선택하면 해당 업종의 나라장터 근거만 연결한다. 선택이 없으면 기존 자동 수집을 적용한다. */
    fun promote(
        tx: DSLContext,
        run: LockedSignupProfileRun,
        accountId: Long,
        companyId: Long,
        primaryIndustryId: Long,
        now: OffsetDateTime,
        selectedIndustryIds: Set<Long>? = null,
    ) {
        val membershipByIndustry = mutableMapOf<Long, Long>()
        (selectedIndustryIds ?: setOf(primaryIndustryId)).forEach { id ->
            membershipByIndustry[id] = insertSelected(tx, accountId, companyId, id, id == primaryIndustryId, now)
        }
        val currentRepresentative = representativeAdapter.lockOrCreate(tx, companyId, now)
        val naraStep = run.step(CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES)
        if (naraStep.status != CompanyProfileEnrichmentStepStatus.SUCCESS) return

        val observations = observationAdapter.findSuccessfulRun(tx, run.id)
        if (observations.isEmpty()) persistenceError("성공한 가입 NARA step에 업종 관측이 없습니다.")
        val activeTargetIds = selectedIndustryIds ?: tx.loadActiveIndustryIds(observations.mapNotNull { it.candidate.matchedIndustryId })
        observations
            .filter { it.candidate.matchedIndustryId in activeTargetIds }
            .groupBy { requireNotNull(it.candidate.matchedIndustryId) }
            .toSortedMap()
            .forEach { (industryId, sourceRows) ->
                val first = sourceRows.first()
                val membershipId =
                    membershipByIndustry.getOrPut(industryId) {
                        insertSecondary(tx, run.id, naraStep.id, first.id, companyId, industryId, now)
                    }
                sourceRows.forEach { source ->
                    insertProvenance(tx, membershipId, companyId, run.id, naraStep.id, source, now)
                }
            }
        val representative = CompanyIndustryRepresentativePolicy.derive(observations)
        if (
            representative.status == CompanyIndustryRepresentativeStatus.SELECTED &&
            representative.selectedIndustryId == primaryIndustryId &&
            currentRepresentative.status == CompanyIndustryRepresentativeStatus.SELECTED &&
            currentRepresentative.selectedIndustryId == primaryIndustryId
        ) {
            representativeAdapter.addProvenance(
                tx,
                AddCompanyIndustryRepresentativeProvenanceCommand(
                    companyId = companyId,
                    runId = run.id,
                    stepId = naraStep.id,
                    candidate = representative,
                    observedAt = requireNotNull(representative.sourceObservation).observedAt,
                    now = now,
                ),
            )
        }
        insertProjectionCursor(tx, companyId, run.id, naraStep.id, observations.first().observedAt, now)
    }

    private fun DSLContext.loadActiveIndustryIds(targetIds: List<Long>): Set<Long> {
        if (targetIds.isEmpty()) return emptySet()
        return select(INDUSTRIES.ID)
            .from(INDUSTRIES)
            .where(INDUSTRIES.ID.`in`(targetIds.distinct()))
            .and(INDUSTRIES.IS_ACTIVE.isTrue)
            .and(INDUSTRIES.DELETED_AT.isNull)
            .orderBy(INDUSTRIES.ID)
            .forKeyShare()
            .fetch(INDUSTRIES.ID)
            .filterNotNull()
            .toSet()
    }

    private fun insertProvenance(
        tx: DSLContext,
        membershipId: Long,
        companyId: Long,
        runId: UUID,
        stepId: UUID,
        source: CompanyIndustryObservation,
        now: OffsetDateTime,
    ) {
        val inserted =
            tx
                .insertInto(COMPANY_INDUSTRY_PROVENANCES)
                .set(COMPANY_INDUSTRY_PROVENANCES.COMPANY_INDUSTRY_ID, membershipId)
                .set(COMPANY_INDUSTRY_PROVENANCES.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRY_PROVENANCES.SOURCE_RUN_ID, runId)
                .set(COMPANY_INDUSTRY_PROVENANCES.SOURCE_STEP_ID, stepId)
                .set(COMPANY_INDUSTRY_PROVENANCES.SOURCE_OBSERVATION_ID, source.id)
                .set(COMPANY_INDUSTRY_PROVENANCES.OBSERVED_AT, source.observedAt)
                .set(COMPANY_INDUSTRY_PROVENANCES.CREATED_AT, now)
                .onConflict(COMPANY_INDUSTRY_PROVENANCES.SOURCE_OBSERVATION_ID)
                .doNothing()
                .execute()
        if (inserted != 1) persistenceError("가입 NARA 업종 provenance가 이미 사용되었습니다.")
    }

    private fun insertProjectionCursor(
        tx: DSLContext,
        companyId: Long,
        runId: UUID,
        stepId: UUID,
        observedAt: OffsetDateTime,
        now: OffsetDateTime,
    ) {
        val cursorInserted =
            tx
                .insertInto(COMPANY_INDUSTRY_PROJECTION_STATES)
                .set(COMPANY_INDUSTRY_PROJECTION_STATES.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRY_PROJECTION_STATES.SOURCE, "NARA_REGISTERED_INDUSTRIES")
                .set(COMPANY_INDUSTRY_PROJECTION_STATES.LAST_RUN_ID, runId)
                .set(COMPANY_INDUSTRY_PROJECTION_STATES.LAST_STEP_ID, stepId)
                .set(COMPANY_INDUSTRY_PROJECTION_STATES.OBSERVED_AT, observedAt)
                .set(COMPANY_INDUSTRY_PROJECTION_STATES.VERSION, 1L)
                .set(COMPANY_INDUSTRY_PROJECTION_STATES.CREATED_AT, now)
                .set(COMPANY_INDUSTRY_PROJECTION_STATES.UPDATED_AT, now)
                .execute()
        if (cursorInserted != 1) persistenceError("가입 NARA 업종 projection cursor를 생성할 수 없습니다.")
    }

    private fun insertSelected(
        tx: DSLContext,
        accountId: Long,
        companyId: Long,
        industryId: Long,
        primary: Boolean,
        now: OffsetDateTime,
    ): Long {
        val membershipId =
            tx
                .insertInto(COMPANY_INDUSTRIES)
                .set(COMPANY_INDUSTRIES.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRIES.INDUSTRY_ID, industryId)
                .set(COMPANY_INDUSTRIES.IS_PRIMARY, primary)
                .set(COMPANY_INDUSTRIES.VALUE_SOURCE, "USER_CONFIRMED")
                .set(COMPANY_INDUSTRIES.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_INDUSTRIES.CONFIRMED_AT, now)
                .set(COMPANY_INDUSTRIES.VERSION, 1L)
                .set(COMPANY_INDUSTRIES.CREATED_AT, now)
                .set(COMPANY_INDUSTRIES.UPDATED_AT, now)
                .returning(COMPANY_INDUSTRIES.ID)
                .fetchOne(COMPANY_INDUSTRIES.ID)
                ?: persistenceError("선택한 회사 업종을 생성할 수 없습니다.")
        insertHistory(tx, membershipId, companyId, industryId, primary, "USER_CONFIRMED", null, null, null, accountId, now)
        return membershipId
    }

    private fun insertSecondary(
        tx: DSLContext,
        runId: UUID,
        stepId: UUID,
        observationId: Long,
        companyId: Long,
        industryId: Long,
        now: OffsetDateTime,
    ): Long = insertAutomatic(tx, runId, stepId, observationId, companyId, industryId, false, now)

    private fun insertAutomatic(
        tx: DSLContext,
        runId: UUID,
        stepId: UUID,
        observationId: Long,
        companyId: Long,
        industryId: Long,
        primary: Boolean,
        now: OffsetDateTime,
    ): Long {
        val membershipId =
            tx
                .insertInto(COMPANY_INDUSTRIES)
                .set(COMPANY_INDUSTRIES.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRIES.INDUSTRY_ID, industryId)
                .set(COMPANY_INDUSTRIES.IS_PRIMARY, primary)
                .set(COMPANY_INDUSTRIES.VALUE_SOURCE, "AUTO_INITIAL")
                .set(COMPANY_INDUSTRIES.SOURCE_RUN_ID, runId)
                .set(COMPANY_INDUSTRIES.SOURCE_STEP_ID, stepId)
                .set(COMPANY_INDUSTRIES.SOURCE_OBSERVATION_ID, observationId)
                .set(COMPANY_INDUSTRIES.CONFIRMED_AT, now)
                .set(COMPANY_INDUSTRIES.VERSION, 1L)
                .set(COMPANY_INDUSTRIES.CREATED_AT, now)
                .set(COMPANY_INDUSTRIES.UPDATED_AT, now)
                .returning(COMPANY_INDUSTRIES.ID)
                .fetchOne(COMPANY_INDUSTRIES.ID)
                ?: persistenceError("가입 보조 회사 업종을 생성할 수 없습니다.")
        insertHistory(tx, membershipId, companyId, industryId, primary, "AUTO_INITIAL", runId, stepId, observationId, null, now)
        return membershipId
    }

    private fun insertHistory(
        tx: DSLContext,
        membershipId: Long,
        companyId: Long,
        industryId: Long,
        primary: Boolean,
        source: String,
        runId: UUID?,
        stepId: UUID?,
        observationId: Long?,
        confirmerId: Long?,
        now: OffsetDateTime,
    ) {
        val inserted =
            tx
                .insertInto(COMPANY_INDUSTRY_HISTORY)
                .set(COMPANY_INDUSTRY_HISTORY.COMPANY_INDUSTRY_ID, membershipId)
                .set(COMPANY_INDUSTRY_HISTORY.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRY_HISTORY.INDUSTRY_ID, industryId)
                .set(COMPANY_INDUSTRY_HISTORY.ACTION, "ADD")
                .set(COMPANY_INDUSTRY_HISTORY.BEFORE_ACTIVE, false)
                .set(COMPANY_INDUSTRY_HISTORY.AFTER_ACTIVE, true)
                .set(COMPANY_INDUSTRY_HISTORY.BEFORE_PRIMARY, false)
                .set(COMPANY_INDUSTRY_HISTORY.AFTER_PRIMARY, primary)
                .set(COMPANY_INDUSTRY_HISTORY.RESULTING_VERSION, 1L)
                .set(COMPANY_INDUSTRY_HISTORY.VALUE_SOURCE, source)
                .set(COMPANY_INDUSTRY_HISTORY.SOURCE_RUN_ID, runId)
                .set(COMPANY_INDUSTRY_HISTORY.SOURCE_STEP_ID, stepId)
                .set(COMPANY_INDUSTRY_HISTORY.SOURCE_OBSERVATION_ID, observationId)
                .set(COMPANY_INDUSTRY_HISTORY.CONFIRMED_BY_ACCOUNT_ID, confirmerId)
                .set(COMPANY_INDUSTRY_HISTORY.VALID_FROM, now)
                .set(COMPANY_INDUSTRY_HISTORY.CREATED_AT, now)
                .execute()
        if (inserted != 1) persistenceError("가입 회사 업종 이력을 생성할 수 없습니다.")
    }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
