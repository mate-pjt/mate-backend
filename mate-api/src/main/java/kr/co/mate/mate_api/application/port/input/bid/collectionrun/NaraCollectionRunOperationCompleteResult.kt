package kr.co.mate.mate_api.application.port.input.bid.collectionrun

import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoverageResult
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus

/**
 * 수집 실행 작업 완료 처리 결과다.
 */
data class NaraCollectionRunOperationCompleteResult(
    val collectionRunId: Long,
    val runStatus: NaraCollectionRunStatus,
    val operation: NaraCollectionRunOperation,
    val operationStatus: NaraCollectionRunOperationStatus,
    val totalNoticeCount: Int,
    val hasRowsCount: Int,
    val noRowsCount: Int,
    val failedCount: Int,
    val targetSummary: NaraCollectionRunTargetSummary?,
    val bidResultSummary: NaraCollectionRunBidResultCompletionSummary?,
    val duplicate: Boolean,
    val coverage: NaraCollectionCoverageResult? = null,
)

/** BID_RESULT complete가 확정한 immutable Run 소유 집계다. */
data class NaraCollectionRunBidResultCompletionSummary(
    val selectedDetailTargetCount: Long,
    val summaryTargets: NaraCollectionRunBidResultTargetSummary,
    val detailTargets: NaraCollectionRunBidResultTargetSummary,
    val sourcePayloadCount: Long,
    val processedPayloadCount: Long,
    val partiallyProcessedPayloadCount: Long,
    val failedPayloadCount: Long,
    val itemCount: Long,
    val failedItemCount: Long,
)
