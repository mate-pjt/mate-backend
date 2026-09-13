package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupClaim
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizedCompanyMergeCleanupResult
import kr.co.mate.mate_api.domain.companymerge.FinalizedCompanyMergeCleanupFailure
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_FINALIZED_CLEANUP_JOBS
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 문서 완료 증거와 현재 보호 조건을 확인한 뒤 회사 소유 자료 삭제와 job 완료를 함께 저장한다. */
@Component
internal class FinalizedCompanyMergeCleanupCompletionWriter(
    private val dsl: DSLContext,
    private val guard: FinalizedCompanyMergeCleanupGuard,
    private val purger: CompanyMergeOwnedDataPurger,
) {
    /**
     * @param claim 성공 정리 작업의 현재 소유자와 시도
     * @param now 완료 요청 시각으로 원본·문서·job 선행 시각과 lease 종료를 다시 확인한다
     * @return 완료, 보호·문서 대기 또는 소유권 상실. 최초 예약 증거가 없으면 문서가 0건이어도 완료하지 않는다
     * @throws RuntimeException 자료 삭제 또는 완료 기록 실패 시 같은 transaction 전체를 rollback한다
     */
    @Transactional
    fun complete(
        claim: CompanyMergeCleanupClaim,
        now: OffsetDateTime,
    ): FinalizedCompanyMergeCleanupResult {
        val locked = guard.lock(claim, now) ?: return FinalizedCompanyMergeCleanupResult.LostLease
        locked.failure?.let { return FinalizedCompanyMergeCleanupResult.Deferred(it) }
        if (locked.job.documentsScheduledAt == null || locked.documents.any { it.status != "PURGED" }) {
            return FinalizedCompanyMergeCleanupResult.Deferred(FinalizedCompanyMergeCleanupFailure.DOCUMENTS_PENDING)
        }
        // 문서 파기가 끝난 원본의 허용된 회사 자료만 지우며 성공 사건과 구성원 이력은 갱신하지 않는다.
        purger.purge(claim.sourceCompanyId)
        val table = COMPANY_MERGE_FINALIZED_CLEANUP_JOBS
        val updated =
            dsl
                .update(table)
                .set(table.STATE, "COMPLETED")
                .setNull(table.LEASE_OWNER)
                .setNull(table.LEASE_UNTIL)
                .setNull(table.NEXT_ATTEMPT_AT)
                .set(table.COMPLETED_AT, locked.effectiveAt)
                .set(table.UPDATED_AT, locked.effectiveAt)
                .where(
                    table.ID.eq(claim.jobId),
                ).and(table.LEASE_OWNER.eq(claim.leaseOwner))
                .and(table.ATTEMPT_COUNT.eq(claim.attemptCount))
                .execute()
        check(updated == 1) { "성공 정리 완료 증거를 저장할 수 없습니다." }
        return FinalizedCompanyMergeCleanupResult.Completed
    }
}
