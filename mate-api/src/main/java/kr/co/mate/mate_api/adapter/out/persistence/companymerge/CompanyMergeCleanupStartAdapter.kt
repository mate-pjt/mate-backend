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
        // 호출자가 잠근 사건과 종료 대상의 실제 시각을 모아 정리 시작과 하위 종료에 함께 사용한다.
        val case = dsl.selectFrom(COMPANY_MERGE_CASES).where(COMPANY_MERGE_CASES.ID.eq(command.caseId)).fetchOne()!!
        val ownedTime = dsl.mergeOwnedWriteTime(listOf(command.sourceCompanyId), case.writeTime(command.startedAt))
        val now = documentWriter.prepare(command.caseId, command.sourceCompanyId, ownedTime)
        notificationWriter.notifyActiveCompanyMembers(
            command.sourceCompanyId,
            command.caseId,
            AccountNotificationType.COMPANY_MERGE_CLEANUP_STARTED,
            now,
        )
        retirementWriter.retire(command.sourceCompanyId, command.endedByAccountId, now)
        documentWriter.schedule(command.caseId, command.sourceCompanyId, now)
        val updated =
            dsl
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.STATUS, CompanyMergeCaseStatus.CLEANUP_PENDING.name)
                .set(COMPANY_MERGE_CASES.CLEANUP_STARTED_AT, now)
                .set(COMPANY_MERGE_CASES.REVISION, command.expectedRevision + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, now)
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
            .set(COMPANY_MERGE_CLEANUP_JOBS.NEXT_ATTEMPT_AT, now)
            .set(COMPANY_MERGE_CLEANUP_JOBS.CREATED_AT, now)
            .set(COMPANY_MERGE_CLEANUP_JOBS.UPDATED_AT, now)
            .execute()
        return true
    }
}
