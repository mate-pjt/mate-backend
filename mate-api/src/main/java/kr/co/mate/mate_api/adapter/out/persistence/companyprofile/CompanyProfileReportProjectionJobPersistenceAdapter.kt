package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.AdvanceCompanyProfileReportProjectionJobCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.ClaimCompanyProfileReportProjectionJobCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionJobPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionJobState
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionJobStatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.FailCompanyProfileReportProjectionJobCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.RetryCompanyProfileReportProjectionJobCommand
import kr.co.mate.mate_api.domain.companyprofile.projection.AuthoritativeReportSnapshotProcessedFact
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionJobClaim
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_REPORT_PROJECTION_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_REPORT_PROJECTION_JOB_FAILURES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** snapshot job 기록과 fenced page 상태 전이만 수행하는 jOOQ adapter다. */
@Repository
class CompanyProfileReportProjectionJobPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProfileReportProjectionJobPort,
    CompanyProfileReportProjectionJobStatePort {
    override fun record(fact: AuthoritativeReportSnapshotProcessedFact) {
        val upperBound =
            dsl
                .select(DSL.coalesce(DSL.max(COMPANIES.ID), 0L))
                .from(COMPANIES)
                .where(COMPANIES.DELETED_AT.isNull)
                .and(
                    DSL.exists(
                        DSL
                            .selectOne()
                            .from(COMPANY_MEMBERSHIPS)
                            .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(COMPANIES.ID))
                            .and(COMPANY_MEMBERSHIPS.STATUS.eq(ACTIVE_MEMBERSHIP_STATUS)),
                    ),
                ).fetchOne(0, Long::class.java) ?: 0L
        dsl
            .insertInto(COMPANY_PROFILE_REPORT_PROJECTION_JOBS)
            .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.ID, UUID.randomUUID())
            .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.SNAPSHOT_ID, fact.snapshotId)
            .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.STATUS, CompanyProfileReportProjectionJobStatus.PENDING.name)
            .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.TARGET_COMPANY_ID_UPPER_BOUND, upperBound)
            .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.CURSOR_COMPANY_ID, 0L)
            .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.PAGE_ATTEMPT_COUNT, 0)
            .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_VERSION, 0L)
            .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.NEXT_ATTEMPT_AT, fact.processedAt)
            .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.PROCESSED_COMPANY_COUNT, 0)
            .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.FAILED_COMPANY_COUNT, 0)
            .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.CREATED_AT, fact.processedAt)
            .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.UPDATED_AT, fact.processedAt)
            .onConflict(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.SNAPSHOT_ID)
            .doNothing()
            .execute()
    }

    override fun findExpiredForUpdate(now: OffsetDateTime): CompanyProfileReportProjectionJobState? =
        stateSelect()
            .where(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.STATUS.eq(CompanyProfileReportProjectionJobStatus.PROCESSING.name))
            .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_UNTIL.le(now))
            .orderBy(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_UNTIL, COMPANY_PROFILE_REPORT_PROJECTION_JOBS.ID)
            .limit(1)
            .forUpdate()
            .skipLocked()
            .fetchOne()
            ?.let(::toState)

    override fun findDueForUpdate(now: OffsetDateTime): CompanyProfileReportProjectionJobState? =
        stateSelect()
            .where(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.STATUS.`in`(DUE_STATUSES))
            .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.NEXT_ATTEMPT_AT.le(now))
            .orderBy(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.NEXT_ATTEMPT_AT, COMPANY_PROFILE_REPORT_PROJECTION_JOBS.ID)
            .limit(1)
            .forUpdate()
            .skipLocked()
            .fetchOne()
            ?.let(::toState)

    override fun claim(command: ClaimCompanyProfileReportProjectionJobCommand): CompanyProfileReportProjectionJobClaim? {
        val state =
            stateSelect()
                .where(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.ID.eq(command.jobId))
                .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.STATUS.eq(command.expectedStatus.name))
                .forUpdate()
                .fetchOne()
                ?.let(::toState)
                ?: return null
        val attempt = state.pageAttemptCount + 1
        val leaseVersion = state.leaseVersion + 1
        val updated =
            dsl
                .update(COMPANY_PROFILE_REPORT_PROJECTION_JOBS)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.STATUS, CompanyProfileReportProjectionJobStatus.PROCESSING.name)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.PAGE_ATTEMPT_COUNT, attempt)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_VERSION, leaseVersion)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_OWNER, command.leaseOwner)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_UNTIL, command.leaseUntil)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LAST_ATTEMPT_STARTED_AT, command.claimedAt)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LAST_FAILURE_CATEGORY, null as String?)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.UPDATED_AT, command.claimedAt)
                .where(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.ID.eq(command.jobId))
                .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.STATUS.eq(command.expectedStatus.name))
                .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_VERSION.eq(state.leaseVersion))
                .execute()
        if (updated != 1) return null
        return CompanyProfileReportProjectionJobClaim(
            jobId = state.id,
            snapshotId = state.snapshotId,
            targetCompanyIdUpperBound = state.targetCompanyIdUpperBound,
            cursorCompanyId = state.cursorCompanyId,
            pageAttemptCount = attempt,
            leaseVersion = leaseVersion,
            leaseOwner = command.leaseOwner,
            leaseUntil = command.leaseUntil,
        )
    }

    override fun findClaimedForUpdate(
        claim: CompanyProfileReportProjectionJobClaim,
        now: OffsetDateTime,
    ): CompanyProfileReportProjectionJobState? =
        stateSelect()
            .where(processingFence(claim.jobId, claim.leaseOwner, claim.leaseVersion))
            .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_UNTIL.gt(now))
            .forUpdate()
            .fetchOne()
            ?.let(::toState)

    override fun markRetry(command: RetryCompanyProfileReportProjectionJobCommand) {
        val updated =
            dsl
                .update(COMPANY_PROFILE_REPORT_PROJECTION_JOBS)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.STATUS, CompanyProfileReportProjectionJobStatus.TRANSIENT_FAILURE.name)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.NEXT_ATTEMPT_AT, command.nextAttemptAt)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_OWNER, null as UUID?)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LAST_FAILURE_CATEGORY, command.failureCategory)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.UPDATED_AT, command.failedAt)
                .where(retryFence(command))
                .execute()
        if (updated != 1) persistenceError("보고서 projection job 재시도를 저장할 수 없습니다.")
    }

    override fun markPermanentFailure(command: FailCompanyProfileReportProjectionJobCommand) {
        val updated =
            dsl
                .update(COMPANY_PROFILE_REPORT_PROJECTION_JOBS)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.STATUS, CompanyProfileReportProjectionJobStatus.PERMANENT_FAILURE.name)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_OWNER, null as UUID?)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LAST_FAILURE_CATEGORY, command.failureCategory)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.COMPLETED_AT, command.failedAt)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.UPDATED_AT, command.failedAt)
                .where(failureFence(command))
                .execute()
        if (updated != 1) persistenceError("보고서 projection job 실패를 저장할 수 없습니다.")
    }

    override fun advance(command: AdvanceCompanyProfileReportProjectionJobCommand) {
        val terminal = command.terminalStatus
        var update =
            dsl
                .update(COMPANY_PROFILE_REPORT_PROJECTION_JOBS)
                .set(
                    COMPANY_PROFILE_REPORT_PROJECTION_JOBS.STATUS,
                    terminal?.name ?: CompanyProfileReportProjectionJobStatus.PENDING.name,
                ).set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.CURSOR_COMPANY_ID, command.page.nextCursorCompanyId)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.PAGE_ATTEMPT_COUNT, 0)
                .set(
                    COMPANY_PROFILE_REPORT_PROJECTION_JOBS.NEXT_ATTEMPT_AT,
                    if (terminal == null) command.advancedAt else null,
                ).set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_OWNER, null as UUID?)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
                .set(
                    COMPANY_PROFILE_REPORT_PROJECTION_JOBS.PROCESSED_COMPANY_COUNT,
                    COMPANY_PROFILE_REPORT_PROJECTION_JOBS.PROCESSED_COMPANY_COUNT.plus(command.page.processedCompanyCount),
                ).set(
                    COMPANY_PROFILE_REPORT_PROJECTION_JOBS.FAILED_COMPANY_COUNT,
                    COMPANY_PROFILE_REPORT_PROJECTION_JOBS.FAILED_COMPANY_COUNT.plus(command.page.failedCompanyCount),
                ).set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LAST_FAILURE_CATEGORY, null as String?)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.UPDATED_AT, command.advancedAt)
        if (terminal != null) {
            update = update.set(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.COMPLETED_AT, command.advancedAt)
        }
        val updated =
            update
                .where(processingFence(command.claim.jobId, command.claim.leaseOwner, command.claim.leaseVersion))
                .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_UNTIL.gt(command.advancedAt))
                .execute()
        if (updated != 1) persistenceError("보고서 projection job page를 전진시킬 수 없습니다.")
        command.page.failures.forEach { failure ->
            dsl
                .insertInto(COMPANY_PROFILE_REPORT_PROJECTION_JOB_FAILURES)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOB_FAILURES.JOB_ID, command.claim.jobId)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOB_FAILURES.COMPANY_ID, failure.companyId)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOB_FAILURES.FAILURE_CODE, failure.code)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_JOB_FAILURES.CREATED_AT, command.advancedAt)
                .onConflict(
                    COMPANY_PROFILE_REPORT_PROJECTION_JOB_FAILURES.JOB_ID,
                    COMPANY_PROFILE_REPORT_PROJECTION_JOB_FAILURES.COMPANY_ID,
                ).doNothing()
                .execute()
        }
    }

    private fun stateSelect() =
        dsl
            .select(
                COMPANY_PROFILE_REPORT_PROJECTION_JOBS.ID,
                COMPANY_PROFILE_REPORT_PROJECTION_JOBS.SNAPSHOT_ID,
                COMPANY_PROFILE_REPORT_PROJECTION_JOBS.STATUS,
                COMPANY_PROFILE_REPORT_PROJECTION_JOBS.TARGET_COMPANY_ID_UPPER_BOUND,
                COMPANY_PROFILE_REPORT_PROJECTION_JOBS.CURSOR_COMPANY_ID,
                COMPANY_PROFILE_REPORT_PROJECTION_JOBS.PAGE_ATTEMPT_COUNT,
                COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_VERSION,
                COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_OWNER,
                COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_UNTIL,
                COMPANY_PROFILE_REPORT_PROJECTION_JOBS.PROCESSED_COMPANY_COUNT,
                COMPANY_PROFILE_REPORT_PROJECTION_JOBS.FAILED_COMPANY_COUNT,
            ).from(COMPANY_PROFILE_REPORT_PROJECTION_JOBS)

    private fun toState(record: Record): CompanyProfileReportProjectionJobState =
        CompanyProfileReportProjectionJobState(
            id = required(record[COMPANY_PROFILE_REPORT_PROJECTION_JOBS.ID], "projection job ID가 없습니다."),
            snapshotId = required(record[COMPANY_PROFILE_REPORT_PROJECTION_JOBS.SNAPSHOT_ID], "projection snapshot ID가 없습니다."),
            status = enumValue(record[COMPANY_PROFILE_REPORT_PROJECTION_JOBS.STATUS], "projection job 상태가 올바르지 않습니다."),
            targetCompanyIdUpperBound =
                required(record[COMPANY_PROFILE_REPORT_PROJECTION_JOBS.TARGET_COMPANY_ID_UPPER_BOUND], "projection 대상 상한이 없습니다."),
            cursorCompanyId = required(record[COMPANY_PROFILE_REPORT_PROJECTION_JOBS.CURSOR_COMPANY_ID], "projection cursor가 없습니다."),
            pageAttemptCount = required(record[COMPANY_PROFILE_REPORT_PROJECTION_JOBS.PAGE_ATTEMPT_COUNT], "projection 시도 횟수가 없습니다."),
            leaseVersion = required(record[COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_VERSION], "projection lease version이 없습니다."),
            leaseOwner = record[COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_OWNER],
            leaseUntil = record[COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_UNTIL],
            processedCompanyCount =
                required(record[COMPANY_PROFILE_REPORT_PROJECTION_JOBS.PROCESSED_COMPANY_COUNT], "projection 성공 수가 없습니다."),
            failedCompanyCount =
                required(record[COMPANY_PROFILE_REPORT_PROJECTION_JOBS.FAILED_COMPANY_COUNT], "projection 실패 수가 없습니다."),
        )

    private fun processingFence(
        jobId: UUID,
        leaseOwner: UUID,
        leaseVersion: Long,
    ): Condition =
        COMPANY_PROFILE_REPORT_PROJECTION_JOBS.ID
            .eq(jobId)
            .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.STATUS.eq(CompanyProfileReportProjectionJobStatus.PROCESSING.name))
            .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_OWNER.eq(leaseOwner))
            .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_VERSION.eq(leaseVersion))

    private fun retryFence(command: RetryCompanyProfileReportProjectionJobCommand): Condition {
        var condition =
            COMPANY_PROFILE_REPORT_PROJECTION_JOBS.ID
                .eq(command.jobId)
                .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.STATUS.eq(command.expectedStatus.name))
                .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_VERSION.eq(command.expectedLeaseVersion))
                .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.PAGE_ATTEMPT_COUNT.eq(command.attemptCount))
        condition =
            if (command.expectedLeaseOwner == null) {
                condition.and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_UNTIL.le(command.failedAt))
            } else {
                condition
                    .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_OWNER.eq(command.expectedLeaseOwner))
                    .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_UNTIL.gt(command.failedAt))
            }
        return condition
    }

    private fun failureFence(command: FailCompanyProfileReportProjectionJobCommand): Condition {
        var condition =
            COMPANY_PROFILE_REPORT_PROJECTION_JOBS.ID
                .eq(command.jobId)
                .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.STATUS.eq(CompanyProfileReportProjectionJobStatus.PROCESSING.name))
                .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_VERSION.eq(command.expectedLeaseVersion))
                .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.PAGE_ATTEMPT_COUNT.eq(4))
        condition =
            if (command.expectedLeaseOwner == null) {
                condition.and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_UNTIL.le(command.failedAt))
            } else {
                condition
                    .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_OWNER.eq(command.expectedLeaseOwner))
                    .and(COMPANY_PROFILE_REPORT_PROJECTION_JOBS.LEASE_UNTIL.gt(command.failedAt))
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
        const val ACTIVE_MEMBERSHIP_STATUS = "ACTIVE"
        val DUE_STATUSES =
            listOf(
                CompanyProfileReportProjectionJobStatus.PENDING.name,
                CompanyProfileReportProjectionJobStatus.TRANSIENT_FAILURE.name,
            )
    }
}
