package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupClaim
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizedCompanyMergeCleanupResult
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_FINALIZED_CLEANUP_JOBS
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 보호 확인과 상세값 제거·문서 예약·최초 예약 증거를 짧은 한 transaction으로 묶는다. */
@Component
internal class FinalizedCompanyMergeCleanupPreparationWriter(
    private val dsl: DSLContext,
    private val guard: FinalizedCompanyMergeCleanupGuard,
    private val details: FinalizedCompanyMergeSourceDetailsWriter,
    private val documents: CompanyMergeDocumentCleanupWriter,
) {
    /**
     * @param claim 성공 정리 작업의 현재 소유자와 시도
     * @param now 준비 요청 시각으로 실제 선행 시각과 lease 종료를 다시 확인한다
     * @return 준비 완료, 보호 보류 또는 lease 상실. 이미 예약된 작업도 현재 보호 조건을 먼저 재검사한다
     * @throws RuntimeException 문서 잠금 실패나 저장 실패 시 모든 준비 변경을 rollback한다
     */
    @Transactional
    fun prepare(
        claim: CompanyMergeCleanupClaim,
        now: OffsetDateTime,
    ): FinalizedCompanyMergeCleanupResult {
        val locked = guard.lock(claim, now) ?: return FinalizedCompanyMergeCleanupResult.LostLease
        locked.failure?.let { return FinalizedCompanyMergeCleanupResult.Deferred(it) }
        if (locked.job.documentsScheduledAt != null) return FinalizedCompanyMergeCleanupResult.Prepared
        // 원본 문서 행은 이미 NOWAIT로 확보했으므로 기존 writer가 다른 작업의 문서 잠금을 기다리지 않는다.
        val effectiveAt = documents.prepare(claim.caseId, claim.sourceCompanyId, locked.effectiveAt)
        if (!effectiveAt.isBefore(claim.leaseUntil)) return FinalizedCompanyMergeCleanupResult.LostLease
        // 문서가 안전한 경우에만 원본 상세값을 비우고 기존 durable purge에 예약한다.
        details.clear(claim.sourceCompanyId, effectiveAt)
        documents.schedule(claim.caseId, claim.sourceCompanyId, effectiveAt)
        val table = COMPANY_MERGE_FINALIZED_CLEANUP_JOBS
        check(
            dsl
                .update(table)
                .set(table.DOCUMENTS_SCHEDULED_AT, effectiveAt)
                .set(table.UPDATED_AT, effectiveAt)
                .where(table.ID.eq(claim.jobId))
                .and(table.DOCUMENTS_SCHEDULED_AT.isNull)
                .execute() == 1,
        ) {
            "성공 정리 문서 예약 증거를 저장할 수 없습니다."
        }
        return FinalizedCompanyMergeCleanupResult.Prepared
    }
}
