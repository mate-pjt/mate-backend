package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.ClaimCompanyProfileEnrichmentStepCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentLeaseFenceMode
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompleteCompanyProfileEnrichmentStepCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.FailCompanyProfileEnrichmentStepCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.RenewCompanyProfileEnrichmentStepLeaseCommand
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStep
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_STEPS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** step의 모든 lease·retry·terminal 상태 SQL을 한 곳에 유지하는 jOOQ adapter다. */
@Repository
class CompanyProfileEnrichmentStepPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProfileEnrichmentStepPersistencePort {
    override fun insertAll(steps: Collection<CompanyProfileEnrichmentStep>) {
        val inserted =
            dsl
                .batch(
                    steps.map { step ->
                        dsl
                            .insertInto(COMPANY_PROFILE_ENRICHMENT_STEPS)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.ID, step.id)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID, step.runId)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE, step.type.name)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS, step.status.name)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.ATTEMPT_COUNT, step.attemptCount)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT, step.nextAttemptAt)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_OWNER, step.leaseOwner)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL, step.leaseUntil)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LAST_ATTEMPT_STARTED_AT, step.lastAttemptStartedAt)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LAST_FAILURE_CATEGORY, step.lastFailureCategory)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.COMPLETED_AT, step.completedAt)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.CREATED_AT, step.createdAt)
                            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.UPDATED_AT, step.updatedAt)
                    },
                ).execute()
        if (inserted.any { it != 1 }) persistenceError("회사 프로필 보강 step을 생성할 수 없습니다.")
    }

    override fun lockRunWithExpiredStep(now: OffsetDateTime): UUID? =
        dsl
            .select(COMPANY_PROFILE_ENRICHMENT_RUNS.ID)
            .from(COMPANY_PROFILE_ENRICHMENT_RUNS)
            .join(COMPANY_PROFILE_ENRICHMENT_STEPS)
            .on(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.eq(COMPANY_PROFILE_ENRICHMENT_RUNS.ID))
            .where(COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS.`in`(ACTIVE_RUN_STATUSES))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS.eq(CompanyProfileEnrichmentStepStatus.PROCESSING.name))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL.le(now))
            .orderBy(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL, COMPANY_PROFILE_ENRICHMENT_STEPS.ID)
            .limit(1)
            .forUpdate()
            .skipLocked()
            .fetchOne(COMPANY_PROFILE_ENRICHMENT_RUNS.ID)

    override fun findExpiredStepForUpdate(
        runId: UUID,
        now: OffsetDateTime,
    ): CompanyProfileEnrichmentStep? =
        stepSelect()
            .where(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.eq(runId))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS.eq(CompanyProfileEnrichmentStepStatus.PROCESSING.name))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL.le(now))
            .orderBy(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL, COMPANY_PROFILE_ENRICHMENT_STEPS.ID)
            .limit(1)
            .forUpdate()
            .fetchOne()
            ?.let(::toStep)

    override fun lockRunWithDueStep(
        now: OffsetDateTime,
        supportedTypes: Set<CompanyProfileEnrichmentStepType>,
    ): UUID? =
        dsl
            .select(COMPANY_PROFILE_ENRICHMENT_RUNS.ID)
            .from(COMPANY_PROFILE_ENRICHMENT_RUNS)
            .join(COMPANY_PROFILE_ENRICHMENT_STEPS)
            .on(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.eq(COMPANY_PROFILE_ENRICHMENT_RUNS.ID))
            .where(COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS.`in`(ACTIVE_RUN_STATUSES))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS.`in`(DUE_STEP_STATUSES))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT.le(now))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE.`in`(supportedTypes.map { it.name }))
            .orderBy(COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT, COMPANY_PROFILE_ENRICHMENT_STEPS.ID)
            .limit(1)
            .forUpdate()
            .skipLocked()
            .fetchOne(COMPANY_PROFILE_ENRICHMENT_RUNS.ID)

    override fun claimDueStep(command: ClaimCompanyProfileEnrichmentStepCommand): CompanyProfileEnrichmentStepClaim? {
        val locked =
            dsl
                .selectFrom(COMPANY_PROFILE_ENRICHMENT_STEPS)
                .where(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.eq(command.runId))
                .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS.`in`(DUE_STEP_STATUSES))
                .and(COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT.le(command.claimedAt))
                .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE.`in`(command.supportedTypes.map { it.name }))
                .orderBy(COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT, COMPANY_PROFILE_ENRICHMENT_STEPS.ID)
                .limit(1)
                .forUpdate()
                .fetchOne()
                ?: return null
        val nextAttempt = required(locked.attemptCount, "보강 step 시도 횟수가 없습니다.") + 1
        val updated =
            dsl
                .update(COMPANY_PROFILE_ENRICHMENT_STEPS)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS, CompanyProfileEnrichmentStepStatus.PROCESSING.name)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.ATTEMPT_COUNT, nextAttempt)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_OWNER, command.leaseOwner)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL, command.leaseUntil)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LAST_ATTEMPT_STARTED_AT, command.claimedAt)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LAST_FAILURE_CATEGORY, null as String?)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.REPORT_SNAPSHOT_ID, null as UUID?)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.UPDATED_AT, command.claimedAt)
                .where(COMPANY_PROFILE_ENRICHMENT_STEPS.ID.eq(locked.id))
                .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS.eq(locked.status))
                .and(COMPANY_PROFILE_ENRICHMENT_STEPS.ATTEMPT_COUNT.eq(locked.attemptCount))
                .execute()
        if (updated != 1) return null
        val run =
            dsl
                .select(
                    COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE,
                    COMPANY_PROFILE_ENRICHMENT_RUNS.ACCOUNT_BUSINESS_CONNECTION_ID,
                    COMPANY_PROFILE_ENRICHMENT_RUNS.COMPANY_ID,
                ).from(COMPANY_PROFILE_ENRICHMENT_RUNS)
                .where(COMPANY_PROFILE_ENRICHMENT_RUNS.ID.eq(command.runId))
                .fetchOne()
                ?: persistenceError("회사 프로필 보강 run을 찾을 수 없습니다.")
        return CompanyProfileEnrichmentStepClaim(
            stepId = required(locked.id, "보강 step ID가 없습니다."),
            runId = command.runId,
            type = enumValue(locked.stepType, "보강 step 종류가 올바르지 않습니다."),
            attemptCount = nextAttempt,
            leaseOwner = command.leaseOwner,
            triggerType = enumValue(run[COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE], "보강 trigger가 올바르지 않습니다."),
            accountBusinessConnectionId = run[COMPANY_PROFILE_ENRICHMENT_RUNS.ACCOUNT_BUSINESS_CONNECTION_ID],
            companyId = run[COMPANY_PROFILE_ENRICHMENT_RUNS.COMPANY_ID],
        )
    }

    override fun findClaimedForUpdate(
        claim: CompanyProfileEnrichmentStepClaim,
        now: OffsetDateTime,
    ): CompanyProfileEnrichmentStep? =
        stepSelect()
            .where(processingFence(claim.stepId, claim.leaseOwner, claim.attemptCount))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL.gt(now))
            .forUpdate()
            .fetchOne()
            ?.let(::toStep)

    override fun renewClaimLease(command: RenewCompanyProfileEnrichmentStepLeaseCommand): OffsetDateTime? {
        require(command.leaseUntil > command.renewedAt) { "Renewed enrichment lease must end after renewal" }
        return dsl
            .update(COMPANY_PROFILE_ENRICHMENT_STEPS)
            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL, command.leaseUntil)
            .where(COMPANY_PROFILE_ENRICHMENT_STEPS.ID.eq(command.stepId))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.eq(command.runId))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS.eq(CompanyProfileEnrichmentStepStatus.PROCESSING.name))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.ATTEMPT_COUNT.eq(command.attemptCount))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_OWNER.eq(command.leaseOwner))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL.gt(command.renewedAt))
            .returning(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL)
            .fetchOne()
            ?.leaseUntil
    }

    override fun markTransientFailure(command: FailCompanyProfileEnrichmentStepCommand) {
        val updated =
            dsl
                .update(COMPANY_PROFILE_ENRICHMENT_STEPS)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS, CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE.name)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT, command.nextAttemptAt)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_OWNER, null as UUID?)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL, null as OffsetDateTime?)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LAST_FAILURE_CATEGORY, command.failureCategory)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.REPORT_SNAPSHOT_ID, null as UUID?)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.UPDATED_AT, command.failedAt)
                .where(failureFence(command))
                .execute()
        if (updated != 1) persistenceError("회사 프로필 보강 재시도 상태를 저장할 수 없습니다.")
    }

    override fun markTerminal(command: CompleteCompanyProfileEnrichmentStepCommand) {
        val updated =
            dsl
                .update(COMPANY_PROFILE_ENRICHMENT_STEPS)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS, command.status.name)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_OWNER, null as UUID?)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL, null as OffsetDateTime?)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LAST_FAILURE_CATEGORY, command.failureCategory)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.REPORT_SNAPSHOT_ID, command.reportSnapshotId)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.COMPLETED_AT, command.completedAt)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.UPDATED_AT, command.completedAt)
                .where(processingFence(command.stepId, command.leaseOwner, command.attemptCount))
                .and(
                    when (command.leaseFenceMode) {
                        CompanyProfileEnrichmentLeaseFenceMode.ACTIVE ->
                            COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL.gt(command.completedAt)

                        CompanyProfileEnrichmentLeaseFenceMode.EXPIRED ->
                            COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL.le(command.completedAt)
                    },
                ).execute()
        if (updated != 1) persistenceError("회사 프로필 보강 terminal 상태를 저장할 수 없습니다.")
    }

    override fun cancelNonTerminal(
        runId: UUID,
        now: OffsetDateTime,
    ): Int =
        dsl
            .update(COMPANY_PROFILE_ENRICHMENT_STEPS)
            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS, CompanyProfileEnrichmentStepStatus.CANCELLED.name)
            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_OWNER, null as UUID?)
            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL, null as OffsetDateTime?)
            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.LAST_FAILURE_CATEGORY, null as String?)
            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.REPORT_SNAPSHOT_ID, null as UUID?)
            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.COMPLETED_AT, now)
            .set(COMPANY_PROFILE_ENRICHMENT_STEPS.UPDATED_AT, now)
            .where(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.eq(runId))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS.notIn(TERMINAL_STEP_STATUSES))
            .execute()

    override fun findStatuses(runId: UUID): List<CompanyProfileEnrichmentStepStatus> =
        dsl
            .select(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS)
            .from(COMPANY_PROFILE_ENRICHMENT_STEPS)
            .where(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.eq(runId))
            .orderBy(COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE)
            .fetch(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS)
            .map { enumValue(it, "보강 step 상태가 올바르지 않습니다.") }

    private fun stepSelect() =
        dsl
            .select(
                COMPANY_PROFILE_ENRICHMENT_STEPS.ID,
                COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID,
                COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE,
                COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS,
                COMPANY_PROFILE_ENRICHMENT_STEPS.ATTEMPT_COUNT,
                COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT,
                COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_OWNER,
                COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL,
                COMPANY_PROFILE_ENRICHMENT_STEPS.LAST_ATTEMPT_STARTED_AT,
                COMPANY_PROFILE_ENRICHMENT_STEPS.LAST_FAILURE_CATEGORY,
                COMPANY_PROFILE_ENRICHMENT_STEPS.COMPLETED_AT,
                COMPANY_PROFILE_ENRICHMENT_STEPS.CREATED_AT,
                COMPANY_PROFILE_ENRICHMENT_STEPS.UPDATED_AT,
            ).from(COMPANY_PROFILE_ENRICHMENT_STEPS)

    private fun toStep(record: Record): CompanyProfileEnrichmentStep =
        CompanyProfileEnrichmentStep(
            id = required(record[COMPANY_PROFILE_ENRICHMENT_STEPS.ID], "보강 step ID가 없습니다."),
            runId = required(record[COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID], "보강 run ID가 없습니다."),
            type = enumValue(record[COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE], "보강 step 종류가 올바르지 않습니다."),
            status = enumValue(record[COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS], "보강 step 상태가 올바르지 않습니다."),
            attemptCount = required(record[COMPANY_PROFILE_ENRICHMENT_STEPS.ATTEMPT_COUNT], "보강 step 시도 횟수가 없습니다."),
            nextAttemptAt = record[COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT],
            leaseOwner = record[COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_OWNER],
            leaseUntil = record[COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL],
            lastAttemptStartedAt = record[COMPANY_PROFILE_ENRICHMENT_STEPS.LAST_ATTEMPT_STARTED_AT],
            lastFailureCategory = record[COMPANY_PROFILE_ENRICHMENT_STEPS.LAST_FAILURE_CATEGORY],
            completedAt = record[COMPANY_PROFILE_ENRICHMENT_STEPS.COMPLETED_AT],
            createdAt = required(record[COMPANY_PROFILE_ENRICHMENT_STEPS.CREATED_AT], "보강 step 생성시각이 없습니다."),
            updatedAt = required(record[COMPANY_PROFILE_ENRICHMENT_STEPS.UPDATED_AT], "보강 step 수정시각이 없습니다."),
        )

    private fun processingFence(
        stepId: UUID,
        leaseOwner: UUID,
        attemptCount: Int,
    ): Condition =
        COMPANY_PROFILE_ENRICHMENT_STEPS.ID
            .eq(stepId)
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS.eq(CompanyProfileEnrichmentStepStatus.PROCESSING.name))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_OWNER.eq(leaseOwner))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.ATTEMPT_COUNT.eq(attemptCount))

    private fun failureFence(command: FailCompanyProfileEnrichmentStepCommand): Condition {
        var condition =
            COMPANY_PROFILE_ENRICHMENT_STEPS.ID
                .eq(command.stepId)
                .and(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.eq(command.runId))
                .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS.eq(CompanyProfileEnrichmentStepStatus.PROCESSING.name))
                .and(COMPANY_PROFILE_ENRICHMENT_STEPS.ATTEMPT_COUNT.eq(command.attemptCount))
        condition =
            if (command.leaseOwner == null) {
                condition.and(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL.le(command.failedAt))
            } else {
                condition
                    .and(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_OWNER.eq(command.leaseOwner))
                    .and(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL.gt(command.failedAt))
            }
        return condition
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
        val ACTIVE_RUN_STATUSES =
            listOf(CompanyProfileEnrichmentRunStatus.PENDING.name, CompanyProfileEnrichmentRunStatus.RUNNING.name)
        val DUE_STEP_STATUSES =
            listOf(CompanyProfileEnrichmentStepStatus.PENDING.name, CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE.name)
        val TERMINAL_STEP_STATUSES = CompanyProfileEnrichmentStepStatus.entries.filter { it.terminal }.map { it.name }
    }
}
