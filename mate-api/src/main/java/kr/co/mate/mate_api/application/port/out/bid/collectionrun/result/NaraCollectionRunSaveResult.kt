package kr.co.mate.mate_api.application.port.out.bid.collectionrun.result

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus

/**
 * DB에 저장된 나라장터 수집 실행 묶음을 application service로 돌려줄 때 사용하는 result다.
 */
data class NaraCollectionRunSaveResult(
    val collectionRunId: Long,
    val collectionRunKey: String,
    val status: NaraCollectionRunStatus,
    val operations: List<NaraCollectionRunOperationSaveResult>,
    val duplicate: Boolean,
)

/**
 * DB에 저장된 수집 실행 작업 상태다.
 */
data class NaraCollectionRunOperationSaveResult(
    val operation: NaraCollectionRunOperation,
    val status: NaraCollectionRunOperationStatus,
)
