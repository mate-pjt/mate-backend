package kr.co.mate.mate_api.application.port.out.companymerge

import java.time.OffsetDateTime

/** 사건을 정리 대기로 바꾸고 원본 회사 종료와 후속 정리 작업을 함께 예약한다. */
fun interface CompanyMergeCleanupStartPort {
    fun start(command: StartCompanyMergeCleanupCommand): Boolean
}

data class StartCompanyMergeCleanupCommand(
    val caseId: Long,
    val sourceCompanyId: Long,
    val expectedRevision: Long,
    val endedByAccountId: Long,
    val startedAt: OffsetDateTime,
)
