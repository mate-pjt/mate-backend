package kr.co.mate.mate_api.application.port.input.bid.collectionrun

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation

/** Airflow가 완료 요청 여부를 판단할 수 있도록 원문 처리 Job을 집계한 결과다. */
data class NaraCollectionRunOperationReadinessResult(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val sourcePayloadCount: Long,
    val pendingPayloadCount: Long,
    val processedPayloadCount: Long,
    val partiallyProcessedPayloadCount: Long,
    val failedPayloadCount: Long,
    val itemCount: Long,
    val failedItemCount: Long,
    val readyToComplete: Boolean,
)
