package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result

/**
 * 수집 실행에 연결된 원문 요청들이 어느 처리 상태에 있는지 집계한 결과다.
 */
data class NaraSourcePayloadJobReadinessResult(
    val totalCount: Long,
    val pendingCount: Long,
    val processedCount: Long,
    val partiallyProcessedCount: Long,
    val failedCount: Long,
    val terminalCount: Long,
    val itemCount: Long,
    val succeededItemCount: Long = 0,
    val failedItemCount: Long,
    val excludedItemCount: Long = 0,
    val invalidTerminalItemCountJobCount: Long = 0,
)
