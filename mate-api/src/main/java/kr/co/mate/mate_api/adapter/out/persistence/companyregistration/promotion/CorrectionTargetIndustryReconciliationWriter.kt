package kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion

import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyIndustryObservationPersistenceAdapter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyIndustryRepresentativePersistenceAdapter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.LockedSignupProfileRun
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryObservation
import kr.co.mate.mate_api.domain.companyprofile.industry.SignupSourceBackedIndustryPromotionPolicy
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyIndustriesRecord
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

/** 번호 정정 뒤 확인된 나라장터 업종만 현재 회사의 자동 영역에 다시 반영한다. */
@Component
class CorrectionTargetIndustryReconciliationWriter(
    private val observationAdapter: CompanyIndustryObservationPersistenceAdapter,
    private val representativeAdapter: CompanyIndustryRepresentativePersistenceAdapter,
) {
    fun reconcile(
        tx: DSLContext,
        run: LockedSignupProfileRun,
        companyId: Long,
        now: OffsetDateTime,
    ): CorrectionTargetIndustryReconciliationResult {
        val step = run.step(CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES)
        if (step.status != CompanyProfileEnrichmentStepStatus.SUCCESS) {
            return CorrectionTargetIndustryReconciliationResult.EMPTY
        }
        val observations = observationAdapter.findSuccessfulRun(tx, run.id)
        if (observations.isEmpty()) persistenceError("성공한 정정 대상 업종 조회에 관측값이 없습니다.")
        val plan =
            SignupSourceBackedIndustryPromotionPolicy.plan(
                observations,
                loadActiveIndustryIds(tx, observations),
            )
        val membershipByIndustry = mutableMapOf<Long, Long>()
        var restored = 0
        var created = 0

        // 정정 대상 관측을 업종 순서대로 확인해 사람 확정값은 보존하고, 닫힌 자동값만 다시 연다.
        plan.memberships.forEach { planned ->
            val outcome =
                reconcileMembership(
                    tx = tx,
                    companyId = companyId,
                    runId = run.id,
                    stepId = step.id,
                    source = planned.source,
                    industryId = planned.industryId,
                    primary = planned.primary,
                    now = now,
                )
            membershipByIndustry[planned.industryId] = outcome.membershipId
            if (outcome.restored) restored++
            if (outcome.created) created++
            if (outcome.recordTargetProvenance) {
                observations
                    .filter { it.candidate.matchedIndustryId == planned.industryId }
                    .forEach { source ->
                        addProvenance(tx, outcome.membershipId, companyId, run.id, step.id, source, now)
                    }
            }
        }
        val representativeChanged =
            representativeAdapter.reconcileAutomaticCorrectionTarget(
                tx = tx,
                companyId = companyId,
                runId = run.id,
                stepId = step.id,
                candidate = plan.representative,
                selectedMembershipId = plan.representative.selectedIndustryId?.let(membershipByIndustry::get),
                now = now,
            )
        saveCursor(tx, companyId, run.id, step.id, observations.first().observedAt, now)
        return CorrectionTargetIndustryReconciliationResult(restored, created, representativeChanged)
    }

    private fun reconcileMembership(
        tx: DSLContext,
        companyId: Long,
        runId: java.util.UUID,
        stepId: java.util.UUID,
        source: CompanyIndustryObservation,
        industryId: Long,
        primary: Boolean,
        now: OffsetDateTime,
    ): MembershipOutcome {
        val rows =
            tx
                .selectFrom(COMPANY_INDUSTRIES)
                .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(companyId))
                .and(COMPANY_INDUSTRIES.INDUSTRY_ID.eq(industryId))
                .orderBy(COMPANY_INDUSTRIES.ID)
                .forUpdate()
                .fetch()
        rows.firstOrNull { it.deletedAt == null && it.valueSource != AUTO_INITIAL }?.let {
            return MembershipOutcome(
                membershipId = required(it.id, "사람이 확정한 회사 업종 ID가 없습니다."),
                restored = false,
                created = false,
                recordTargetProvenance = false,
            )
        }
        rows.firstOrNull { it.deletedAt == null && it.valueSource == AUTO_INITIAL }?.let {
            if (it.sourceObservationId != source.id) persistenceError("정정 전 자동 업종이 아직 해제되지 않았습니다.")
            return MembershipOutcome(
                membershipId = required(it.id, "자동 회사 업종 ID가 없습니다."),
                restored = false,
                created = false,
                recordTargetProvenance = true,
            )
        }
        val automaticRows = rows.filter { it.valueSource == AUTO_INITIAL }
        if (automaticRows.size > 1) persistenceError("같은 업종의 자동 이력이 둘 이상이라 복원할 수 없습니다.")
        val existing = automaticRows.singleOrNull()
        if (existing == null) {
            return MembershipOutcome(
                membershipId = insert(tx, companyId, runId, stepId, source.id, industryId, primary, now),
                restored = false,
                created = true,
                recordTargetProvenance = true,
            )
        }
        return MembershipOutcome(
            membershipId = restore(tx, existing, runId, stepId, source.id, primary, now),
            restored = true,
            created = false,
            recordTargetProvenance = true,
        )
    }

    private fun restore(
        tx: DSLContext,
        current: CompanyIndustriesRecord,
        runId: java.util.UUID,
        stepId: java.util.UUID,
        observationId: Long,
        primary: Boolean,
        now: OffsetDateTime,
    ): Long {
        val id = required(current.id, "복원할 자동 업종 ID가 없습니다.")
        val version = required(current.version, "복원할 자동 업종 버전이 없습니다.")
        closeHistory(tx, id, now)
        val updated =
            tx
                .update(COMPANY_INDUSTRIES)
                .set(COMPANY_INDUSTRIES.IS_PRIMARY, primary)
                .set(COMPANY_INDUSTRIES.SOURCE_RUN_ID, runId)
                .set(COMPANY_INDUSTRIES.SOURCE_STEP_ID, stepId)
                .set(COMPANY_INDUSTRIES.SOURCE_OBSERVATION_ID, observationId)
                .set(COMPANY_INDUSTRIES.CONFIRMED_AT, now)
                .set(COMPANY_INDUSTRIES.VERSION, version + 1L)
                .setNull(COMPANY_INDUSTRIES.DELETED_AT)
                .set(COMPANY_INDUSTRIES.UPDATED_AT, now)
                .where(COMPANY_INDUSTRIES.ID.eq(id))
                .and(COMPANY_INDUSTRIES.VERSION.eq(version))
                .and(COMPANY_INDUSTRIES.DELETED_AT.isNotNull)
                .execute()
        if (updated != 1) persistenceError("자동 업종 복원이 다른 요청과 충돌했습니다.")
        appendHistory(
            tx,
            id,
            required(current.companyId, "회사 ID가 없습니다."),
            required(current.industryId, "업종 ID가 없습니다."),
            version + 1L,
            primary,
            runId,
            stepId,
            observationId,
            now,
        )
        return id
    }

    private fun insert(
        tx: DSLContext,
        companyId: Long,
        runId: java.util.UUID,
        stepId: java.util.UUID,
        observationId: Long,
        industryId: Long,
        primary: Boolean,
        now: OffsetDateTime,
    ): Long {
        val id =
            tx
                .insertInto(COMPANY_INDUSTRIES)
                .set(COMPANY_INDUSTRIES.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRIES.INDUSTRY_ID, industryId)
                .set(COMPANY_INDUSTRIES.IS_PRIMARY, primary)
                .set(COMPANY_INDUSTRIES.VALUE_SOURCE, AUTO_INITIAL)
                .set(COMPANY_INDUSTRIES.SOURCE_RUN_ID, runId)
                .set(COMPANY_INDUSTRIES.SOURCE_STEP_ID, stepId)
                .set(COMPANY_INDUSTRIES.SOURCE_OBSERVATION_ID, observationId)
                .set(COMPANY_INDUSTRIES.CONFIRMED_AT, now)
                .set(COMPANY_INDUSTRIES.VERSION, 1L)
                .set(COMPANY_INDUSTRIES.CREATED_AT, now)
                .set(COMPANY_INDUSTRIES.UPDATED_AT, now)
                .returningResult(COMPANY_INDUSTRIES.ID)
                .fetchOne(COMPANY_INDUSTRIES.ID)
                ?: persistenceError("정정 대상 자동 업종을 생성할 수 없습니다.")
        appendHistory(tx, id, companyId, industryId, 1L, primary, runId, stepId, observationId, now)
        return id
    }

    private fun closeHistory(
        tx: DSLContext,
        membershipId: Long,
        now: OffsetDateTime,
    ) {
        val closed =
            tx
                .update(COMPANY_INDUSTRY_HISTORY)
                .set(COMPANY_INDUSTRY_HISTORY.VALID_TO, now)
                .where(COMPANY_INDUSTRY_HISTORY.COMPANY_INDUSTRY_ID.eq(membershipId))
                .and(COMPANY_INDUSTRY_HISTORY.VALID_TO.isNull)
                .execute()
        if (closed != 1) persistenceError("현재 자동 업종 이력을 닫을 수 없습니다.")
    }

    private fun appendHistory(
        tx: DSLContext,
        membershipId: Long,
        companyId: Long,
        industryId: Long,
        version: Long,
        primary: Boolean,
        runId: java.util.UUID,
        stepId: java.util.UUID,
        observationId: Long,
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
                .set(COMPANY_INDUSTRY_HISTORY.RESULTING_VERSION, version)
                .set(COMPANY_INDUSTRY_HISTORY.VALUE_SOURCE, AUTO_INITIAL)
                .set(COMPANY_INDUSTRY_HISTORY.SOURCE_RUN_ID, runId)
                .set(COMPANY_INDUSTRY_HISTORY.SOURCE_STEP_ID, stepId)
                .set(COMPANY_INDUSTRY_HISTORY.SOURCE_OBSERVATION_ID, observationId)
                .set(COMPANY_INDUSTRY_HISTORY.VALID_FROM, now)
                .set(COMPANY_INDUSTRY_HISTORY.CREATED_AT, now)
                .execute()
        if (inserted != 1) persistenceError("정정 대상 자동 업종 이력을 저장할 수 없습니다.")
    }

    private fun addProvenance(
        tx: DSLContext,
        membershipId: Long,
        companyId: Long,
        runId: java.util.UUID,
        stepId: java.util.UUID,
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
        if (inserted == 0) {
            val exact =
                tx.fetchExists(
                    tx
                        .selectOne()
                        .from(COMPANY_INDUSTRY_PROVENANCES)
                        .where(COMPANY_INDUSTRY_PROVENANCES.SOURCE_OBSERVATION_ID.eq(source.id))
                        .and(COMPANY_INDUSTRY_PROVENANCES.COMPANY_INDUSTRY_ID.eq(membershipId))
                        .and(COMPANY_INDUSTRY_PROVENANCES.COMPANY_ID.eq(companyId))
                        .and(COMPANY_INDUSTRY_PROVENANCES.SOURCE_RUN_ID.eq(runId))
                        .and(COMPANY_INDUSTRY_PROVENANCES.SOURCE_STEP_ID.eq(stepId)),
                )
            if (!exact) persistenceError("업종 관측 근거가 다른 회사 업종에 이미 연결되어 있습니다.")
        }
    }

    private fun loadActiveIndustryIds(
        tx: DSLContext,
        observations: List<CompanyIndustryObservation>,
    ): Set<Long> {
        val ids = observations.mapNotNull { it.candidate.matchedIndustryId }.distinct()
        if (ids.isEmpty()) return emptySet()
        return tx
            .select(INDUSTRIES.ID)
            .from(INDUSTRIES)
            .where(INDUSTRIES.ID.`in`(ids))
            .and(INDUSTRIES.IS_ACTIVE.isTrue)
            .and(INDUSTRIES.DELETED_AT.isNull)
            .orderBy(INDUSTRIES.ID)
            .forKeyShare()
            .fetch(INDUSTRIES.ID)
            .filterNotNull()
            .toSet()
    }

    private fun saveCursor(
        tx: DSLContext,
        companyId: Long,
        runId: java.util.UUID,
        stepId: java.util.UUID,
        observedAt: OffsetDateTime,
        now: OffsetDateTime,
    ) {
        val inserted =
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
                .onConflictDoNothing()
                .execute()
        if (inserted == 0) {
            val exact =
                tx.fetchExists(
                    tx
                        .selectOne()
                        .from(COMPANY_INDUSTRY_PROJECTION_STATES)
                        .where(COMPANY_INDUSTRY_PROJECTION_STATES.COMPANY_ID.eq(companyId))
                        .and(COMPANY_INDUSTRY_PROJECTION_STATES.SOURCE.eq("NARA_REGISTERED_INDUSTRIES"))
                        .and(COMPANY_INDUSTRY_PROJECTION_STATES.LAST_RUN_ID.eq(runId))
                        .and(COMPANY_INDUSTRY_PROJECTION_STATES.LAST_STEP_ID.eq(stepId)),
                )
            if (!exact) persistenceError("회사 업종 재구성 위치가 다른 자료를 가리킵니다.")
        }
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class MembershipOutcome(
        val membershipId: Long,
        val restored: Boolean,
        val created: Boolean,
        val recordTargetProvenance: Boolean,
    )

    private companion object {
        const val AUTO_INITIAL = "AUTO_INITIAL"
    }
}

data class CorrectionTargetIndustryReconciliationResult(
    val restored: Int,
    val created: Int,
    val representativeChanged: Boolean,
) {
    companion object {
        val EMPTY = CorrectionTargetIndustryReconciliationResult(0, 0, false)
    }
}
