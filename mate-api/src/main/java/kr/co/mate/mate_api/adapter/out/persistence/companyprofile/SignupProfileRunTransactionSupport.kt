package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentPolicy
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_STEPS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.util.UUID

/** Connection transaction 안에서만 SIGNUP run과 세 step의 생성·잠금·취소를 수행한다. */
@Component
class SignupProfileRunTransactionSupport {
    /** 신규 connection과 같은 transaction에 PENDING run과 고정 세 step을 생성한다. */
    fun insert(
        tx: DSLContext,
        connectionId: UUID,
        accountId: Long,
        businessNumber: BusinessNumber,
        runId: UUID,
        stepIds: Map<CompanyProfileEnrichmentStepType, UUID>,
        now: OffsetDateTime,
    ) {
        require(stepIds.keys == CompanyProfileEnrichmentPolicy.STEP_ORDER.toSet()) { "Signup step IDs must contain the exact step set" }
        val insertedRun =
            tx
                .insertInto(COMPANY_PROFILE_ENRICHMENT_RUNS)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.ID, runId)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.ACCOUNT_BUSINESS_CONNECTION_ID, connectionId)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.BUSINESS_NUMBER, businessNumber.value)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.REQUESTED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE, "SIGNUP")
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS, CompanyProfileEnrichmentRunStatus.PENDING.name)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.TOTAL_STEPS, CompanyProfileEnrichmentPolicy.TOTAL_STEPS)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_STEPS, 0)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.CREATED_AT, now)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.UPDATED_AT, now)
                .execute()
        if (insertedRun != 1) persistenceError("가입 프로필 보강 run을 생성할 수 없습니다.")

        val insertedSteps =
            tx
                .batch(
                    CompanyProfileEnrichmentPolicy.STEP_ORDER.map { type ->
                        tx
                            .insertInto(COMPANY_PROFILE_ENRICHMENT_STEPS)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.ID, requireNotNull(stepIds[type]))
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID, runId)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE, type.name)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS, CompanyProfileEnrichmentStepStatus.PENDING.name)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.ATTEMPT_COUNT, 0)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT, now)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.CREATED_AT, now)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.UPDATED_AT, now)
                    },
                ).execute()
        if (insertedSteps.size != CompanyProfileEnrichmentPolicy.TOTAL_STEPS || insertedSteps.any { it != 1 }) {
            persistenceError("가입 프로필 보강 step을 정확히 세 건 생성할 수 없습니다.")
        }
    }

    /** Connection의 역사상 유일한 SIGNUP run과 exact 세 step을 잠근다. */
    fun lock(
        tx: DSLContext,
        connectionId: UUID,
    ): LockedSignupProfileRun? {
        val run =
            tx
                .selectFrom(COMPANY_PROFILE_ENRICHMENT_RUNS)
                .where(COMPANY_PROFILE_ENRICHMENT_RUNS.ACCOUNT_BUSINESS_CONNECTION_ID.eq(connectionId))
                .and(COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE.eq("SIGNUP"))
                .forUpdate()
                .fetchOne()
                ?: return null
        val steps =
            tx
                .selectFrom(COMPANY_PROFILE_ENRICHMENT_STEPS)
                .where(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.eq(run.id))
                .orderBy(COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE)
                .forUpdate()
                .fetch()
                .map { step ->
                    LockedSignupProfileStep(
                        id = required(step.id, "가입 프로필 보강 step ID가 없습니다."),
                        type = enumValue(step.stepType, "가입 프로필 보강 step 종류가 올바르지 않습니다."),
                        status = enumValue(step.status, "가입 프로필 보강 step 상태가 올바르지 않습니다."),
                        reportSnapshotId = step.reportSnapshotId,
                    )
                }.sortedBy { CompanyProfileEnrichmentPolicy.STEP_ORDER.indexOf(it.type) }
        runCatching { CompanyProfileEnrichmentPolicy.requireCompleteStepSet(steps.map(LockedSignupProfileStep::type)) }
            .getOrElse { persistenceError("가입 프로필 보강 step 집합이 올바르지 않습니다.") }
        return LockedSignupProfileRun(
            id = required(run.id, "가입 프로필 보강 run ID가 없습니다."),
            connectionId = required(run.accountBusinessConnectionId, "가입 프로필 보강 connection ID가 없습니다."),
            businessNumber = BusinessNumber(required(run.businessNumber, "가입 프로필 보강 사업자번호가 없습니다.").trim()),
            requestedByAccountId = required(run.requestedByAccountId, "가입 프로필 보강 요청자가 없습니다."),
            status = enumValue(run.status, "가입 프로필 보강 run 상태가 올바르지 않습니다."),
            totalSteps = required(run.totalSteps, "가입 프로필 보강 전체 step 수가 없습니다."),
            completedSteps = required(run.completedSteps, "가입 프로필 보강 완료 step 수가 없습니다."),
            steps = steps,
            businessClosed = run.ntsBusinessStatus == NtsBusinessStatus.CLOSED.name,
        )
    }

    /** PENDING/RUNNING run만 세 terminal step으로 취소하며 COMPLETED run은 불변으로 둔다. */
    fun cancelActive(
        tx: DSLContext,
        locked: LockedSignupProfileRun,
        now: OffsetDateTime,
    ): Boolean {
        if (locked.status !in ACTIVE_RUN_STATUSES) return false
        val updatedSteps =
            tx
                .update(COMPANY_PROFILE_ENRICHMENT_STEPS)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS, CompanyProfileEnrichmentStepStatus.CANCELLED.name)
                .setNull(COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT)
                .setNull(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_OWNER)
                .setNull(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL)
                .setNull(COMPANY_PROFILE_ENRICHMENT_STEPS.LAST_FAILURE_CATEGORY)
                .setNull(COMPANY_PROFILE_ENRICHMENT_STEPS.REPORT_SNAPSHOT_ID)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.COMPLETED_AT, now)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.UPDATED_AT, now)
                .where(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.eq(locked.id))
                .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS.notIn(TERMINAL_STEP_STATUSES))
                .execute()
        val expectedUpdates = locked.steps.count { !it.status.terminal }
        if (updatedSteps != expectedUpdates) persistenceError("가입 프로필 보강 step 취소 상태가 충돌했습니다.")
        val updatedRun =
            tx
                .update(COMPANY_PROFILE_ENRICHMENT_RUNS)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS, CompanyProfileEnrichmentRunStatus.CANCELLED.name)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_STEPS, CompanyProfileEnrichmentPolicy.TOTAL_STEPS)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_AT, now)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.UPDATED_AT, now)
                .where(COMPANY_PROFILE_ENRICHMENT_RUNS.ID.eq(locked.id))
                .and(COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS.`in`(ACTIVE_RUN_STATUSES.map { it.name }))
                .execute()
        if (updatedRun != 1) persistenceError("가입 프로필 보강 run 취소 상태가 충돌했습니다.")
        return true
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T = runCatching { enumValueOf<T>(required(value, message)) }.getOrElse { persistenceError(message) }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        val ACTIVE_RUN_STATUSES = setOf(CompanyProfileEnrichmentRunStatus.PENDING, CompanyProfileEnrichmentRunStatus.RUNNING)
        val TERMINAL_STEP_STATUSES = CompanyProfileEnrichmentStepStatus.entries.filter { it.terminal }.map { it.name }
    }
}

/** 등록·해제 transaction이 잠근 SIGNUP run과 exact 세 step이다. */
data class LockedSignupProfileRun(
    val id: UUID,
    val connectionId: UUID,
    val businessNumber: BusinessNumber,
    val requestedByAccountId: Long,
    val status: CompanyProfileEnrichmentRunStatus,
    val totalSteps: Int,
    val completedSteps: Int,
    val steps: List<LockedSignupProfileStep>,
    val businessClosed: Boolean = false,
) {
    /** 실패 terminal도 포함하여 회사 등록이 가능한 완결 상태인지 나타낸다. */
    val readyForRegistration: Boolean =
        status == CompanyProfileEnrichmentRunStatus.COMPLETED &&
            totalSteps == CompanyProfileEnrichmentPolicy.TOTAL_STEPS &&
            completedSteps == CompanyProfileEnrichmentPolicy.TOTAL_STEPS &&
            steps.size == CompanyProfileEnrichmentPolicy.TOTAL_STEPS &&
            steps.all { it.status.terminal }

    /** 고정 세 step 중 요청한 source step을 정확히 하나 반환한다. */
    fun step(type: CompanyProfileEnrichmentStepType): LockedSignupProfileStep = requireNotNull(steps.singleOrNull { it.type == type })
}

/** 등록 승격에 필요한 SIGNUP step의 terminal 상태와 고정 report snapshot 근거다. */
data class LockedSignupProfileStep(
    val id: UUID,
    val type: CompanyProfileEnrichmentStepType,
    val status: CompanyProfileEnrichmentStepStatus,
    val reportSnapshotId: UUID?,
)
