package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** source 문서를 기존 purge worker가 처리할 상태로만 전환한다. */
@Component
internal class CompanyMergeDocumentCleanupWriter(
    private val dsl: DSLContext,
) {
    /**
     * 기존 문서 잠금 순서로 정리 대상 행을 확보하고 공통 정리 시작 시각의 하한을 계산한다.
     * @param caseId 문서 정리를 소유하는 합치기 사건 ID
     * @param sourceCompanyId 호출자가 회사와 소유 행 잠금을 보유한 종료 대상 회사
     * @param requestedAt 사건과 종료 대상에서 계산한 시각 하한
     * @return 잠근 문서의 선행 시각도 포함한 마이크로초 정밀도의 정리 시작 시각
     * @throws IllegalStateException 문서가 다른 정리 사건에 연결되어 있으면 호출 transaction을 실패시킨다
     */
    fun prepare(
        caseId: Long,
        sourceCompanyId: Long,
        requestedAt: OffsetDateTime,
    ): OffsetDateTime {
        val documents =
            dsl
                .selectFrom(COMPANY_DOCUMENTS)
                .where(COMPANY_DOCUMENTS.COMPANY_ID.eq(sourceCompanyId))
                .orderBy(COMPANY_DOCUMENTS.ID)
                .forUpdate()
                .fetch()
        // 문서 worker도 이 행을 잠그므로 잠금 후 읽은 최신 시각을 삭제·purge 예약의 하한으로 쓴다.
        val effectiveAt =
            CompanyMergeWriteTime.resolve(
                requestedAt,
                *documents.flatMap { listOf(it.createdAt, it.updatedAt, it.deletedAt) }.toTypedArray(),
            )
        check(
            !dsl.fetchExists(
                COMPANY_DOCUMENTS,
                COMPANY_DOCUMENTS.COMPANY_ID
                    .eq(sourceCompanyId)
                    .and(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID.isNotNull)
                    .and(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID.ne(caseId)),
            ),
        ) { "회사 문서가 다른 정리 작업에 연결되어 있습니다." }
        return effectiveAt
    }

    /**
     * prepare가 잠근 문서에 사건·회사 종료와 동일한 시각으로 삭제와 purge 예약을 저장한다.
     * @param caseId 문서 정리를 소유하는 합치기 사건 ID
     * @param sourceCompanyId 같은 transaction에서 prepare로 잠근 회사 ID
     * @param now prepare에서 반환한 공통 정리 시작 시각
     */
    fun schedule(
        caseId: Long,
        sourceCompanyId: Long,
        now: OffsetDateTime,
    ) {
        dsl
            .update(COMPANY_DOCUMENTS)
            .set(COMPANY_DOCUMENTS.STATUS, "DELETED")
            .set(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID, caseId)
            .set(COMPANY_DOCUMENTS.DELETED_AT, now)
            .set(COMPANY_DOCUMENTS.PURGE_AFTER, now)
            .set(COMPANY_DOCUMENTS.PURGE_STATE, "PENDING")
            .set(COMPANY_DOCUMENTS.PURGE_ATTEMPT_COUNT, 0)
            .set(COMPANY_DOCUMENTS.PURGE_NEXT_ATTEMPT_AT, now)
            .set(COMPANY_DOCUMENTS.UPDATED_AT, now)
            .where(COMPANY_DOCUMENTS.COMPANY_ID.eq(sourceCompanyId))
            .and(COMPANY_DOCUMENTS.STATUS.eq("ACTIVE"))
            .execute()
        attachPending(caseId, sourceCompanyId)
        attachRetry(caseId, sourceCompanyId, now)
        dsl
            .update(COMPANY_DOCUMENTS)
            .set(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID, caseId)
            .set(COMPANY_DOCUMENTS.PURGE_AFTER, COMPANY_DOCUMENTS.DELETED_AT)
            .where(COMPANY_DOCUMENTS.COMPANY_ID.eq(sourceCompanyId))
            .and(COMPANY_DOCUMENTS.STATUS.eq("DELETED"))
            .and(COMPANY_DOCUMENTS.PURGE_STATE.eq("PROCESSING"))
            .and(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID.isNull)
            .execute()
    }

    private fun attachPending(
        caseId: Long,
        sourceCompanyId: Long,
    ) {
        dsl
            .update(COMPANY_DOCUMENTS)
            .set(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID, caseId)
            .set(COMPANY_DOCUMENTS.PURGE_AFTER, COMPANY_DOCUMENTS.DELETED_AT)
            .set(COMPANY_DOCUMENTS.PURGE_NEXT_ATTEMPT_AT, COMPANY_DOCUMENTS.DELETED_AT)
            .where(COMPANY_DOCUMENTS.COMPANY_ID.eq(sourceCompanyId))
            .and(COMPANY_DOCUMENTS.STATUS.eq("DELETED"))
            .and(COMPANY_DOCUMENTS.PURGE_STATE.eq("PENDING"))
            .and(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID.isNull)
            .execute()
    }

    private fun attachRetry(
        caseId: Long,
        sourceCompanyId: Long,
        now: OffsetDateTime,
    ) {
        val retryAt =
            DSL.field(
                "{0} + INTERVAL '1 microsecond'",
                OffsetDateTime::class.java,
                COMPANY_DOCUMENTS.PURGE_LAST_FAILED_AT,
            )
        dsl
            .update(COMPANY_DOCUMENTS)
            .set(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID, caseId)
            .set(COMPANY_DOCUMENTS.PURGE_AFTER, COMPANY_DOCUMENTS.DELETED_AT)
            .set(COMPANY_DOCUMENTS.PURGE_NEXT_ATTEMPT_AT, DSL.greatest(DSL.inline(now), retryAt))
            .where(COMPANY_DOCUMENTS.COMPANY_ID.eq(sourceCompanyId))
            .and(COMPANY_DOCUMENTS.STATUS.eq("DELETED"))
            .and(COMPANY_DOCUMENTS.PURGE_STATE.eq("RETRY_WAIT"))
            .and(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID.isNull)
            .execute()
    }
}
