package kr.co.mate.mate_api.application.port.out.companymerge

import java.time.OffsetDateTime

/** 사건을 정리 대기로 바꾸고 원본 회사 종료와 후속 정리 작업을 함께 예약한다. */
fun interface CompanyMergeCleanupStartPort {
    /**
     * 호출자가 잠근 사건과 회사의 정리를 동일 transaction에서 시작한다.
     * 실제 종료 대상과 잠근 문서의 선행 시각을 반영하여 회사·문서·사건·작업에 공통 시작 시각을 기록한다.
     * @param command 잠근 사건·원본 회사와 기대 revision, 종료 실행자 및 요청 시작 시각
     * @return 모든 정리 시작 기록을 저장하면 true
     * @throws IllegalStateException 다른 문서 정리와 충돌하거나 일부 저장에 실패하면 전체 transaction을 rollback한다
     */
    fun start(command: StartCompanyMergeCleanupCommand): Boolean
}

data class StartCompanyMergeCleanupCommand(
    val caseId: Long,
    val sourceCompanyId: Long,
    val expectedRevision: Long,
    val endedByAccountId: Long,
    val startedAt: OffsetDateTime,
)
