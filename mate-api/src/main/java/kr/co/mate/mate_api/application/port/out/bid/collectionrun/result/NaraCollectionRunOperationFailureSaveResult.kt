package kr.co.mate.mate_api.application.port.out.bid.collectionrun.result

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus

/** DB에서 실패와 후속 작업 종료를 확정한 결과다. */
data class NaraCollectionRunOperationFailureSaveResult(
    val collectionRunId: Long,
    val runStatus: NaraCollectionRunStatus,
    val operation: NaraCollectionRunOperation,
    val operationStatus: NaraCollectionRunOperationStatus,
    val skippedOperations: List<NaraCollectionRunOperation>,
    val abortedOperations: List<NaraCollectionRunOperation>,
    val duplicate: Boolean,
)
