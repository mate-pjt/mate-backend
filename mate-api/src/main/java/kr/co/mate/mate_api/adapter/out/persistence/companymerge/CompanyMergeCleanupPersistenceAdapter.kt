package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.ClaimCompanyMergeCleanupCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupClaim
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupCompletion
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.RetryCompanyMergeCleanupCommand
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CLEANUP_JOBS
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/** 정리 job 한 건의 lease를 잡고 문서 완료 확인 뒤 허용된 DB 데이터와 case를 함께 닫는다. */
@Repository
class CompanyMergeCleanupPersistenceAdapter(
    private val dsl: DSLContext,
    private val ownedDataPurger: CompanyMergeOwnedDataPurger,
) : CompanyMergeCleanupPersistencePort {
    @Transactional
    override fun claimNext(command: ClaimCompanyMergeCleanupCommand): CompanyMergeCleanupClaim? {
        val job =
            dsl
                .selectFrom(COMPANY_MERGE_CLEANUP_JOBS)
                .where(claimableAt(CompanyMergeWriteTime.resolve(command.claimedAt)))
                .orderBy(
                    DSL.coalesce(
                        COMPANY_MERGE_CLEANUP_JOBS.NEXT_ATTEMPT_AT,
                        COMPANY_MERGE_CLEANUP_JOBS.LEASE_UNTIL,
                        COMPANY_MERGE_CLEANUP_JOBS.CREATED_AT,
                    ),
                    COMPANY_MERGE_CLEANUP_JOBS.ID,
                ).limit(1)
                .forUpdate()
                .skipLocked()
                .fetchOne() ?: return null
        val claimedAt = CompanyMergeWriteTime.resolve(command.claimedAt, job.createdAt, job.updatedAt, job.lastStartedAt)
        val leaseUntil = claimedAt.plus(Duration.between(command.claimedAt, command.leaseUntil))
        val attemptCount = requireNotNull(job.attemptCount) + 1
        val updated =
            dsl
                .update(COMPANY_MERGE_CLEANUP_JOBS)
                .set(COMPANY_MERGE_CLEANUP_JOBS.STATE, PROCESSING)
                .set(COMPANY_MERGE_CLEANUP_JOBS.ATTEMPT_COUNT, attemptCount)
                .set(COMPANY_MERGE_CLEANUP_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                .set(COMPANY_MERGE_CLEANUP_JOBS.LEASE_OWNER, command.leaseOwner)
                .set(COMPANY_MERGE_CLEANUP_JOBS.LEASE_UNTIL, leaseUntil)
                .set(COMPANY_MERGE_CLEANUP_JOBS.LAST_STARTED_AT, claimedAt)
                .set(COMPANY_MERGE_CLEANUP_JOBS.UPDATED_AT, claimedAt)
                .where(COMPANY_MERGE_CLEANUP_JOBS.ID.eq(requireNotNull(job.id)))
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

    @Transactional
    override fun complete(
        claim: CompanyMergeCleanupClaim,
        completedAt: OffsetDateTime,
    ): CompanyMergeCleanupCompletion {
        val locked =
            dsl
                .selectFrom(COMPANY_MERGE_CLEANUP_JOBS)
                .where(processingLease(claim))
                .and(COMPANY_MERGE_CLEANUP_JOBS.LEASE_UNTIL.gt(CompanyMergeWriteTime.resolve(completedAt)))
                .forUpdate()
                .fetchOne() ?: return CompanyMergeCleanupCompletion.LOST_LEASE
        val case =
            dsl
                .selectFrom(COMPANY_MERGE_CASES)
                .where(COMPANY_MERGE_CASES.ID.eq(claim.caseId))
                .and(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID.eq(claim.sourceCompanyId))
                .forUpdate()
                .fetchOne() ?: error("회사 합치기 정리 case를 찾을 수 없습니다.")
        if (case.status != CompanyMergeCaseStatus.CLEANUP_PENDING.name) {
            return CompanyMergeCleanupCompletion.LOST_LEASE
        }
        // purge 완료 시각과 미완료 수를 한 SQL snapshot에서 읽어 두 조회 사이의 worker 완료를 놓치지 않는다.
        val documents =
            dsl
                .select(
                    DSL.max(COMPANY_DOCUMENTS.PURGED_AT).filterWhere(COMPANY_DOCUMENTS.STATUS.eq("PURGED")),
                    DSL.count().filterWhere(COMPANY_DOCUMENTS.STATUS.ne("PURGED")),
                ).from(COMPANY_DOCUMENTS)
                .where(COMPANY_DOCUMENTS.COMPANY_ID.eq(claim.sourceCompanyId))
                .fetchOne()!!
        val effectiveAt = case.writeTime(completedAt, locked.createdAt, locked.updatedAt, locked.lastStartedAt, documents.value1())
        if (!effectiveAt.isBefore(requireNotNull(locked.leaseUntil))) return CompanyMergeCleanupCompletion.LOST_LEASE
        if (requireNotNull(documents.value2()) > 0) {
            return CompanyMergeCleanupCompletion.DOCUMENTS_PENDING
        }

        ownedDataPurger.purge(claim.sourceCompanyId)
        val caseUpdated =
            dsl
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.STATUS, CompanyMergeCaseStatus.CLEANUP_COMPLETED.name)
                .set(COMPANY_MERGE_CASES.CLEANUP_COMPLETED_AT, effectiveAt)
                .set(COMPANY_MERGE_CASES.REVISION, requireNotNull(case.revision) + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, effectiveAt)
                .where(COMPANY_MERGE_CASES.ID.eq(claim.caseId))
                .and(COMPANY_MERGE_CASES.REVISION.eq(requireNotNull(case.revision)))
                .and(COMPANY_MERGE_CASES.STATUS.eq(CompanyMergeCaseStatus.CLEANUP_PENDING.name))
                .execute()
        check(caseUpdated == 1) { "회사 합치기 정리 완료 상태를 저장할 수 없습니다." }
        val jobUpdated =
            dsl
                .update(COMPANY_MERGE_CLEANUP_JOBS)
                .set(COMPANY_MERGE_CLEANUP_JOBS.STATE, COMPLETED)
                .set(COMPANY_MERGE_CLEANUP_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                .set(COMPANY_MERGE_CLEANUP_JOBS.LEASE_OWNER, null as UUID?)
                .set(COMPANY_MERGE_CLEANUP_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
                .set(COMPANY_MERGE_CLEANUP_JOBS.COMPLETED_AT, effectiveAt)
                .set(COMPANY_MERGE_CLEANUP_JOBS.UPDATED_AT, effectiveAt)
                .where(processingLease(claim))
                .execute()
        check(jobUpdated == 1) { "회사 합치기 정리 job을 완료할 수 없습니다." }
        return CompanyMergeCleanupCompletion.COMPLETED
    }

    @Transactional
    override fun markRetry(command: RetryCompanyMergeCleanupCommand): Boolean {
        // 단일 조건부 UPDATE의 현재 행을 하한으로 사용해 lease 소유권 검사와 재시도 저장을 분리하지 않는다.
        val failedAt =
            DSL.greatest(
                DSL.`val`(command.failedAt.truncatedTo(ChronoUnit.MICROS)),
                COMPANY_MERGE_CLEANUP_JOBS.CREATED_AT,
                COMPANY_MERGE_CLEANUP_JOBS.UPDATED_AT,
                COMPANY_MERGE_CLEANUP_JOBS.LAST_STARTED_AT,
            )
        val nextAttemptAt =
            DSL.field(
                "{0} + ({1} - {2})",
                OffsetDateTime::class.java,
                failedAt,
                DSL.`val`(command.nextAttemptAt),
                DSL.`val`(command.failedAt),
            )
        return dsl
            .update(COMPANY_MERGE_CLEANUP_JOBS)
            .set(COMPANY_MERGE_CLEANUP_JOBS.STATE, RETRY_WAIT)
            .set(COMPANY_MERGE_CLEANUP_JOBS.NEXT_ATTEMPT_AT, nextAttemptAt)
            .set(COMPANY_MERGE_CLEANUP_JOBS.LEASE_OWNER, null as UUID?)
            .set(COMPANY_MERGE_CLEANUP_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
            .set(COMPANY_MERGE_CLEANUP_JOBS.UPDATED_AT, failedAt)
            .where(COMPANY_MERGE_CLEANUP_JOBS.ID.eq(command.jobId))
            .and(COMPANY_MERGE_CLEANUP_JOBS.STATE.eq(PROCESSING))
            .and(COMPANY_MERGE_CLEANUP_JOBS.LEASE_OWNER.eq(command.leaseOwner))
            .and(COMPANY_MERGE_CLEANUP_JOBS.ATTEMPT_COUNT.eq(command.attemptCount))
            .and(COMPANY_MERGE_CLEANUP_JOBS.LEASE_UNTIL.gt(failedAt))
            .execute() == 1
    }

    private fun claimableAt(now: OffsetDateTime): Condition =
        COMPANY_MERGE_CLEANUP_JOBS.STATE
            .`in`(PENDING, RETRY_WAIT)
            .and(COMPANY_MERGE_CLEANUP_JOBS.NEXT_ATTEMPT_AT.le(now))
            .or(
                COMPANY_MERGE_CLEANUP_JOBS.STATE
                    .eq(PROCESSING)
                    .and(COMPANY_MERGE_CLEANUP_JOBS.LEASE_UNTIL.le(now)),
            )

    private fun processingLease(claim: CompanyMergeCleanupClaim): Condition =
        COMPANY_MERGE_CLEANUP_JOBS.ID
            .eq(claim.jobId)
            .and(COMPANY_MERGE_CLEANUP_JOBS.CASE_ID.eq(claim.caseId))
            .and(COMPANY_MERGE_CLEANUP_JOBS.SOURCE_COMPANY_ID.eq(claim.sourceCompanyId))
            .and(COMPANY_MERGE_CLEANUP_JOBS.STATE.eq(PROCESSING))
            .and(COMPANY_MERGE_CLEANUP_JOBS.LEASE_OWNER.eq(claim.leaseOwner))
            .and(COMPANY_MERGE_CLEANUP_JOBS.ATTEMPT_COUNT.eq(claim.attemptCount))

    private companion object {
        const val PENDING = "PENDING"
        const val PROCESSING = "PROCESSING"
        const val RETRY_WAIT = "RETRY_WAIT"
        const val COMPLETED = "COMPLETED"
    }
}
