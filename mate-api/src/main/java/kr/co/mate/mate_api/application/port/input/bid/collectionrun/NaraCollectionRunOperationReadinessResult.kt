package kr.co.mate.mate_api.application.port.input.bid.collectionrun

import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoverageResult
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
    val bidResultStage: NaraCollectionRunBidResultStage?,
    val readyToComplete: Boolean,
    val coverage: NaraCollectionCoverageResult? = null,
)

/** BID_RESULT의 summary/detail 실행 단계를 명시적으로 전달한다. */
data class NaraCollectionRunBidResultStage(
    val readyToFinalizeDetailTargets: Boolean,
    val detailTargetsFinalized: Boolean,
    val selectedDetailTargetCount: Long?,
    val summary: NaraCollectionRunBidResultPhaseSummary,
    val detail: NaraCollectionRunBidResultPhaseSummary,
)

data class NaraCollectionRunBidResultPhaseSummary(
    val targets: NaraCollectionRunBidResultTargetSummary,
    val payloads: NaraCollectionRunBidResultPayloadSummary,
)

data class NaraCollectionRunBidResultTargetSummary(
    val selectedTargetCount: Long,
    val pendingTargetCount: Long,
    val sourcePayloadReceivedTargetCount: Long,
    val noDataTargetCount: Long,
    val externalCallFailedTargetCount: Long,
    val noticeDeletedTargetCount: Long,
)

data class NaraCollectionRunBidResultPayloadSummary(
    val sourcePayloadCount: Long,
    val pendingPayloadCount: Long,
    val processedPayloadCount: Long,
    val partiallyProcessedPayloadCount: Long,
    val failedPayloadCount: Long,
)

/** 자동 수집 Run snapshot의 수신, 실패, 제외와 미도착 대상 수를 집계한 결과다. */
data class NaraCollectionRunTargetSummary(
    val selectedTargetCount: Long,
    val sourcePayloadReceivedTargetCount: Long,
    val externalCallFailedTargetCount: Long,
    val skippedTargetCount: Long,
    val missingTargetCount: Long,
)
