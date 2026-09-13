package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.ClaimCompanyMergeCleanupCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupClaim
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizedCompanyMergeCleanupPort
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizedCompanyMergeCleanupResult
import kr.co.mate.mate_api.application.port.out.companymerge.RetryCompanyMergeCleanupCommand
import kr.co.mate.mate_api.domain.companymerge.FinalizedCompanyMergeCleanupFailure
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_FINALIZED_CLEANUP_JOBS
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.sql.SQLException
import java.time.Duration
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/** 성공 전용 job의 짧은 claim/retry transaction과 준비·완료 writer를 연결한다. */
@Repository
internal class FinalizedCompanyMergeCleanupPersistenceAdapter(
    private val dsl: DSLContext,
    private val preparation: FinalizedCompanyMergeCleanupPreparationWriter,
    private val completion: FinalizedCompanyMergeCleanupCompletionWriter,
) : FinalizedCompanyMergeCleanupPort {
    @Transactional
    override fun claimNext(command: ClaimCompanyMergeCleanupCommand): CompanyMergeCleanupClaim? {
        require(command.leaseUntil.isAfter(command.claimedAt))
        require(Duration.between(command.claimedAt, command.leaseUntil) >= Duration.ofNanos(1000))
        val job =
            dsl
                .selectFrom(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS)
                .where(claimableAt(CompanyMergeWriteTime.resolve(command.claimedAt)))
                .orderBy(
                    DSL.coalesce(
                        COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.NEXT_ATTEMPT_AT,
                        COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.LEASE_UNTIL,
                        COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.CREATED_AT,
                    ),
                    COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.ID,
                ).limit(1)
                .forUpdate()
                .skipLocked()
                .fetchOne() ?: return null
        val claimedAt = CompanyMergeWriteTime.resolve(command.claimedAt, job.createdAt, job.updatedAt, job.lastStartedAt)
        val leaseUntil = claimedAt.plus(Duration.between(command.claimedAt, command.leaseUntil).truncatedTo(ChronoUnit.MICROS))
        val attemptCount = requireNotNull(job.attemptCount) + 1
        val updated =
            dsl
                .update(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS)
                .set(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.STATE, PROCESSING)
                .set(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.ATTEMPT_COUNT, attemptCount)
                .set(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                .set(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.LEASE_OWNER, command.leaseOwner)
                .set(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.LEASE_UNTIL, leaseUntil)
                .set(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.LAST_STARTED_AT, claimedAt)
                .set(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.UPDATED_AT, claimedAt)
                .where(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.ID.eq(requireNotNull(job.id)))
                .and(claimableAt(claimedAt))
                .execute()
        if (updated != 1) return null
        return CompanyMergeCleanupClaim(
            requireNotNull(job.id),
            requireNotNull(job.caseId),
            requireNotNull(job.sourceCompanyId),
            command.leaseOwner,
            attemptCount,
            leaseUntil,
        )
    }

    override fun prepare(
        claim: CompanyMergeCleanupClaim,
        now: OffsetDateTime,
    ): FinalizedCompanyMergeCleanupResult = afterRollback { preparation.prepare(claim, now) }

    override fun complete(
        claim: CompanyMergeCleanupClaim,
        now: OffsetDateTime,
    ): FinalizedCompanyMergeCleanupResult = afterRollback { completion.complete(claim, now) }

    /** writer의 transaction proxy가 잠금 실패를 전부 rollback한 뒤 비대기 잠금 사유로 변환한다. */
    private fun afterRollback(block: () -> FinalizedCompanyMergeCleanupResult): FinalizedCompanyMergeCleanupResult =
        try {
            block()
        } catch (exception: RuntimeException) {
            if (generateSequence(exception as Throwable?) { it.cause }.filterIsInstance<SQLException>().any { it.sqlState == "55P03" }) {
                FinalizedCompanyMergeCleanupResult.Deferred(FinalizedCompanyMergeCleanupFailure.DOCUMENT_LOCK_BUSY)
            } else {
                throw exception
            }
        }

    @Transactional
    override fun markRetry(
        command: RetryCompanyMergeCleanupCommand,
        failure: FinalizedCompanyMergeCleanupFailure,
    ): Boolean {
        require(Duration.between(command.failedAt, command.nextAttemptAt) >= Duration.ofNanos(1000))
        val retryDelay = Duration.between(command.failedAt, command.nextAttemptAt).truncatedTo(ChronoUnit.MICROS)
        // 단일 조건부 UPDATE의 현재 행을 하한으로 사용해 lease 소유권 검사와 재시도 저장을 분리하지 않는다.
        val failedAt =
            DSL.greatest(
                DSL.`val`(command.failedAt.truncatedTo(ChronoUnit.MICROS)),
                COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.CREATED_AT,
                COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.UPDATED_AT,
                COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.LAST_STARTED_AT,
            )
        val nextAttemptAt =
            DSL.field(
                "{0} + ({1} - {2})",
                OffsetDateTime::class.java,
                failedAt,
                DSL.`val`(command.failedAt.truncatedTo(ChronoUnit.MICROS).plus(retryDelay)),
                DSL.`val`(command.failedAt.truncatedTo(ChronoUnit.MICROS)),
            )
        return dsl
            .update(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS)
            .set(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.STATE, RETRY_WAIT)
            .set(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.NEXT_ATTEMPT_AT, nextAttemptAt)
            .set(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.LEASE_OWNER, null as UUID?)
            .set(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
            .set(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.LAST_FAILED_AT, failedAt)
            .set(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.LAST_FAILURE_CODE, failure.name)
            .set(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.UPDATED_AT, failedAt)
            .where(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.ID.eq(command.jobId))
            .and(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.STATE.eq(PROCESSING))
            .and(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.LEASE_OWNER.eq(command.leaseOwner))
            .and(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.ATTEMPT_COUNT.eq(command.attemptCount))
            .and(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.LEASE_UNTIL.gt(failedAt))
            .execute() == 1
    }

    /** 예정 시각 정각부터 대기 작업을, lease 종료 정각부터 중단 작업을 인계한다. */
    private fun claimableAt(now: OffsetDateTime): Condition =
        COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.STATE
            .`in`(PENDING, RETRY_WAIT)
            .and(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.NEXT_ATTEMPT_AT.le(now))
            .or(
                COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.STATE
                    .eq(PROCESSING)
                    .and(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.LEASE_UNTIL.le(now)),
            )

    private companion object {
        const val PENDING = "PENDING"
        const val PROCESSING = "PROCESSING"
        const val RETRY_WAIT = "RETRY_WAIT"
    }
}
