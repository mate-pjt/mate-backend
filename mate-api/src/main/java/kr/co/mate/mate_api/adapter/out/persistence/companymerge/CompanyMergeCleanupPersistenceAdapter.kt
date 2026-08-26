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
import java.time.OffsetDateTime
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
                .where(claimableAt(command.claimedAt))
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
        val attemptCount = requireNotNull(job.attemptCount) + 1
        val updated =
            dsl
                .update(COMPANY_MERGE_CLEANUP_JOBS)
                .set(COMPANY_MERGE_CLEANUP_JOBS.STATE, PROCESSING)
                .set(COMPANY_MERGE_CLEANUP_JOBS.ATTEMPT_COUNT, attemptCount)
                .set(COMPANY_MERGE_CLEANUP_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                .set(COMPANY_MERGE_CLEANUP_JOBS.LEASE_OWNER, command.leaseOwner)
                .set(COMPANY_MERGE_CLEANUP_JOBS.LEASE_UNTIL, command.leaseUntil)
                .set(COMPANY_MERGE_CLEANUP_JOBS.LAST_STARTED_AT, command.claimedAt)
                .set(COMPANY_MERGE_CLEANUP_JOBS.UPDATED_AT, command.claimedAt)
                .where(COMPANY_MERGE_CLEANUP_JOBS.ID.eq(requireNotNull(job.id)))
                .and(claimableAt(command.claimedAt))
                .execute()
        if (updated != 1) return null
        return CompanyMergeCleanupClaim(
            requireNotNull(job.id),
            requireNotNull(job.caseId),
            requireNotNull(job.sourceCompanyId),
            command.leaseOwner,
            attemptCount,
            command.leaseUntil,
        )
    }

    @Transactional
    override fun complete(
        claim: CompanyMergeCleanupClaim,
        completedAt: OffsetDateTime,
    ): CompanyMergeCleanupCompletion {
        val locked =
            dsl
                .select(COMPANY_MERGE_CLEANUP_JOBS.ID)
                .from(COMPANY_MERGE_CLEANUP_JOBS)
                .where(processingLease(claim))
                .and(COMPANY_MERGE_CLEANUP_JOBS.LEASE_UNTIL.gt(completedAt))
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
        if (hasUnpurgedDocuments(claim.sourceCompanyId)) {
            return CompanyMergeCleanupCompletion.DOCUMENTS_PENDING
        }

        ownedDataPurger.purge(claim.sourceCompanyId)
        val caseUpdated =
            dsl
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.STATUS, CompanyMergeCaseStatus.CLEANUP_COMPLETED.name)
                .set(COMPANY_MERGE_CASES.CLEANUP_COMPLETED_AT, completedAt)
                .set(COMPANY_MERGE_CASES.REVISION, requireNotNull(case.revision) + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, completedAt)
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
                .set(COMPANY_MERGE_CLEANUP_JOBS.COMPLETED_AT, completedAt)
                .set(COMPANY_MERGE_CLEANUP_JOBS.UPDATED_AT, completedAt)
                .where(processingLease(claim))
                .execute()
        check(jobUpdated == 1) { "회사 합치기 정리 job을 완료할 수 없습니다." }
        return CompanyMergeCleanupCompletion.COMPLETED
    }

    @Transactional
    override fun markRetry(command: RetryCompanyMergeCleanupCommand): Boolean =
        dsl
            .update(COMPANY_MERGE_CLEANUP_JOBS)
            .set(COMPANY_MERGE_CLEANUP_JOBS.STATE, RETRY_WAIT)
            .set(COMPANY_MERGE_CLEANUP_JOBS.NEXT_ATTEMPT_AT, command.nextAttemptAt)
            .set(COMPANY_MERGE_CLEANUP_JOBS.LEASE_OWNER, null as UUID?)
            .set(COMPANY_MERGE_CLEANUP_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
            .set(COMPANY_MERGE_CLEANUP_JOBS.UPDATED_AT, command.failedAt)
            .where(COMPANY_MERGE_CLEANUP_JOBS.ID.eq(command.jobId))
            .and(COMPANY_MERGE_CLEANUP_JOBS.STATE.eq(PROCESSING))
            .and(COMPANY_MERGE_CLEANUP_JOBS.LEASE_OWNER.eq(command.leaseOwner))
            .and(COMPANY_MERGE_CLEANUP_JOBS.ATTEMPT_COUNT.eq(command.attemptCount))
            .and(COMPANY_MERGE_CLEANUP_JOBS.LEASE_UNTIL.gt(command.failedAt))
            .execute() == 1

    private fun hasUnpurgedDocuments(sourceCompanyId: Long): Boolean =
        dsl.fetchExists(
            COMPANY_DOCUMENTS,
            COMPANY_DOCUMENTS.COMPANY_ID
                .eq(sourceCompanyId)
                .and(COMPANY_DOCUMENTS.STATUS.ne("PURGED")),
        )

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
