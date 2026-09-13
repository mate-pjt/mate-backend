package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_FINALIZED_CLEANUP_JOBS
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 호출자의 회사·사건 잠금과 transaction에 참여하여 성공 정리 작업을 단 한 번 등록한다. */
@Component
class FinalizedCompanyMergeCleanupRegistrationWriter(
    private val dsl: DSLContext,
) {
    /**
     * 새 성공 저장 또는 과거 대상 재검사가 끝난 transaction에서 작업을 등록한다.
     * @param caseId 회사 다음으로 잠근 성공 사건
     * @param sourceCompanyId 삭제 종료가 확인된 원본 회사
     * @param registeredAt 사건·회사 선행 시각을 반영한 등록 시각
     * @return 새 작업이면 true, 동일 사건과 원본의 작업이 이미 있으면 false
     * @throws IllegalStateException 다른 사건과 원본 조합이 UNIQUE 소유권을 가지면 전체 등록을 거절한다
     * @throws org.springframework.transaction.IllegalTransactionStateException 호출 transaction이 없으면 거절한다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun register(
        caseId: Long,
        sourceCompanyId: Long,
        registeredAt: OffsetDateTime,
    ): Boolean {
        val now = CompanyMergeWriteTime.resolve(registeredAt)
        val table = COMPANY_MERGE_FINALIZED_CLEANUP_JOBS
        val inserted =
            dsl
                .insertInto(table)
                .set(table.CASE_ID, caseId)
                .set(table.SOURCE_COMPANY_ID, sourceCompanyId)
                .set(table.STATE, "PENDING")
                .set(table.ATTEMPT_COUNT, 0)
                .set(table.NEXT_ATTEMPT_AT, now)
                .set(table.CREATED_AT, now)
                .set(table.UPDATED_AT, now)
                .onConflictDoNothing()
                .execute()
        if (inserted == 1) return true
        // UNIQUE 충돌을 성공으로 숨기지 않고 실제 소유자가 같은 사건·원본 조합인지 확인한다.
        check(dsl.fetchExists(table, table.CASE_ID.eq(caseId).and(table.SOURCE_COMPANY_ID.eq(sourceCompanyId)))) {
            "성공 정리 작업의 원본 소유자가 다릅니다."
        }
        return false
    }
}
