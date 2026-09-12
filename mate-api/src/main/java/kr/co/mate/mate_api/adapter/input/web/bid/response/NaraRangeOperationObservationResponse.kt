package kr.co.mate.mate_api.adapter.input.web.bid.response

/** 현재 시도에 연결된 실행의 실제 작업·원문 집계다. 전체 상세 확보율이나 미공개 여부로 해석하지 않는다. */
data class NaraRangeOperationObservationResponse(
    val operation: String,
    val status: String,
    val sourcePayloadCount: Long,
    val pendingPayloadCount: Long,
    val processedPayloadCount: Long,
    val partiallyProcessedPayloadCount: Long,
    val failedPayloadCount: Long,
    val itemCount: Long,
    val failedItemCount: Long,
)
