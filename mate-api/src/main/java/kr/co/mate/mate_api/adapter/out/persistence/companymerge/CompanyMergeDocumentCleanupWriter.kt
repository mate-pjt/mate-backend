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
    fun schedule(
        caseId: Long,
        sourceCompanyId: Long,
        now: OffsetDateTime,
    ) {
        dsl
            .select(COMPANY_DOCUMENTS.ID)
            .from(COMPANY_DOCUMENTS)
            .where(COMPANY_DOCUMENTS.COMPANY_ID.eq(sourceCompanyId))
            .orderBy(COMPANY_DOCUMENTS.ID)
            .forUpdate()
            .fetch()
        check(
            !dsl.fetchExists(
                COMPANY_DOCUMENTS,
                COMPANY_DOCUMENTS.COMPANY_ID
                    .eq(sourceCompanyId)
                    .and(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID.isNotNull)
                    .and(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID.ne(caseId)),
            ),
        ) { "회사 문서가 다른 정리 작업에 연결되어 있습니다." }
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
