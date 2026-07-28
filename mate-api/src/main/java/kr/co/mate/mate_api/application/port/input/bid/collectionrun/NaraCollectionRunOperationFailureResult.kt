package kr.co.mate.mate_api.application.port.input.bid.collectionrun

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus

/** 최종 실패와 후속 작업 중단을 원자적으로 확정한 결과다. */
data class NaraCollectionRunOperationFailureResult(
    val collectionRunId: Long,
    val runStatus: NaraCollectionRunStatus,
    val operation: NaraCollectionRunOperation,
    val operationStatus: NaraCollectionRunOperationStatus,
    val skippedOperations: List<NaraCollectionRunOperation>,
    val abortedOperations: List<NaraCollectionRunOperation>,
    val duplicate: Boolean,
)
