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
    val targetSummary: NaraCollectionRunTargetSummary?,
    val readyToComplete: Boolean,
)

/** 자동 BASE_AMOUNT Run snapshot에서 집계한 대상별 결과 도착 상태다. */
data class NaraCollectionRunTargetSummary(
    val selectedTargetCount: Long,
    val sourcePayloadReceivedTargetCount: Long,
    val externalCallFailedTargetCount: Long,
    val missingTargetCount: Long,
)
