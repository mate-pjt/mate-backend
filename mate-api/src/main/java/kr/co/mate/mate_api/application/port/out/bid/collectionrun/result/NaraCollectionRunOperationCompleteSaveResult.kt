package kr.co.mate.mate_api.application.port.out.bid.collectionrun.result

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultCompletionRecord
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus

/**
 * 수집 실행 작업 완료 저장 결과다.
 */
data class NaraCollectionRunOperationCompleteSaveResult(
    val collectionRunId: Long,
    val runStatus: NaraCollectionRunStatus,
    val operation: NaraCollectionRunOperation,
    val operationStatus: NaraCollectionRunOperationStatus,
    val totalNoticeCount: Int,
    val hasRowsCount: Int,
    val noRowsCount: Int,
    val failedCount: Int,
    val bidResultCompletion: BidNoticeResultCompletionRecord? = null,
    val duplicate: Boolean,
)
