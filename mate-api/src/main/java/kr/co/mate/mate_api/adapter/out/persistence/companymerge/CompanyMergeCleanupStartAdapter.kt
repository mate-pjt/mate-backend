package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupStartPort
import kr.co.mate.mate_api.application.port.out.companymerge.StartCompanyMergeCleanupCommand
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CLEANUP_JOBS
import org.jooq.DSLContext
import org.springframework.stereotype.Component

/** 사건을 정리 대기로 바꾸면서 원본 회사 종료, 문서 삭제 예약, 후속 작업 생성을 함께 저장한다. */
@Component
internal class CompanyMergeCleanupStartAdapter(
    private val dsl: DSLContext,
    private val retirementWriter: CompanyMergeSourceRetirementWriter,
    private val documentWriter: CompanyMergeDocumentCleanupWriter,
    private val notificationWriter: CompanyMergeNotificationWriter,
) : CompanyMergeCleanupStartPort {
    override fun start(command: StartCompanyMergeCleanupCommand): Boolean {
        retirementWriter.lockOwnedRows(command.sourceCompanyId)
        notificationWriter.notifyActiveCompanyMembers(
            command.sourceCompanyId,
            command.caseId,
            AccountNotificationType.COMPANY_MERGE_CLEANUP_STARTED,
            command.startedAt,
        )
        retirementWriter.retire(command.sourceCompanyId, command.endedByAccountId, command.startedAt)
        documentWriter.schedule(command.caseId, command.sourceCompanyId, command.startedAt)
        val updated =
            dsl
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.STATUS, CompanyMergeCaseStatus.CLEANUP_PENDING.name)
                .set(COMPANY_MERGE_CASES.CLEANUP_STARTED_AT, command.startedAt)
                .set(COMPANY_MERGE_CASES.REVISION, command.expectedRevision + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, command.startedAt)
                .where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
                .and(COMPANY_MERGE_CASES.REVISION.eq(command.expectedRevision))
                .execute()
        check(updated == 1) { "회사 합치기 정리 상태를 저장할 수 없습니다." }
        dsl
            .insertInto(COMPANY_MERGE_CLEANUP_JOBS)
            .set(COMPANY_MERGE_CLEANUP_JOBS.CASE_ID, command.caseId)
            .set(COMPANY_MERGE_CLEANUP_JOBS.SOURCE_COMPANY_ID, command.sourceCompanyId)
            .set(COMPANY_MERGE_CLEANUP_JOBS.STATE, "PENDING")
            .set(COMPANY_MERGE_CLEANUP_JOBS.ATTEMPT_COUNT, 0)
            .set(COMPANY_MERGE_CLEANUP_JOBS.NEXT_ATTEMPT_AT, command.startedAt)
            .set(COMPANY_MERGE_CLEANUP_JOBS.CREATED_AT, command.startedAt)
            .set(COMPANY_MERGE_CLEANUP_JOBS.UPDATED_AT, command.startedAt)
            .execute()
        return true
    }
}
