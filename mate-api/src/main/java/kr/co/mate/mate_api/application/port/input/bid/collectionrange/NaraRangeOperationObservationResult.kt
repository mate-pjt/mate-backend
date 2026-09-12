package kr.co.mate.mate_api.application.port.input.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus

/** 해당 실행의 실제 작업 상태와 원문 처리 집계다. item은 공고 수가 아니며 0이 미공개를 뜻하지 않는다. */
data class NaraRangeOperationObservationResult(
    val operation: NaraCollectionRunOperation,
    val status: NaraCollectionRunOperationStatus,
    val sourcePayloadCount: Long,
    /** 접수·처리 중·재시도 대기 원문의 합이다. */
    val pendingPayloadCount: Long,
    val processedPayloadCount: Long,
    val partiallyProcessedPayloadCount: Long,
    val failedPayloadCount: Long,
    val itemCount: Long,
    val failedItemCount: Long,
)
