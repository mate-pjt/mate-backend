package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunBidResultPayloadSummary
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunBidResultPhaseSummary
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunBidResultStage
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunBidResultTargetSummary
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunTargetSummary
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation

/** Airflow에 나라장터 수집 작업의 완료 준비 상태를 돌려주는 response DTO다. */
@Schema(description = "나라장터 수집 실행 작업 완료 준비 상태")
data class NaraCollectionRunOperationReadinessResponse(
    @field:Schema(description = "수집 실행 묶음 ID", example = "101")
    val collectionRunId: Long,
    @field:Schema(description = "완료 준비 상태를 조회한 작업 이름", example = "BID_NOTICE_LIST")
    val operation: NaraCollectionRunOperation,
    @field:Schema(description = "수집 실행 작업에 연결된 원문 처리 Job 수", example = "3")
    val sourcePayloadCount: Long,
    @field:Schema(description = "아직 처리 중인 원문 처리 Job 수", example = "1")
    val pendingPayloadCount: Long,
    @field:Schema(description = "정상 처리된 원문 처리 Job 수", example = "2")
    val processedPayloadCount: Long,
    @field:Schema(description = "일부 item 처리에 실패한 원문 처리 Job 수", example = "0")
    val partiallyProcessedPayloadCount: Long,
    @field:Schema(description = "최종 실패한 원문 처리 Job 수", example = "0")
    val failedPayloadCount: Long,
    @field:Schema(description = "원문 처리 Job의 전체 item 수", example = "200")
    val itemCount: Long,
    @field:Schema(description = "원문 처리 Job의 실패 item 수", example = "0")
    val failedItemCount: Long,
    @field:Schema(description = "자동 BASE_AMOUNT 또는 PURCHASE_ITEM Run의 대상 결과 집계이며 그 외 작업은 null")
    val targetSummary: NaraCollectionRunTargetSummaryResponse?,
    @field:Schema(description = "BID_RESULT의 summary/detail 단계 집계이며 그 외 작업은 null")
    val bidResultStage: NaraCollectionRunBidResultStageResponse?,
    @field:Schema(description = "모든 비동기 처리가 끝나 완료 여부를 판단할 수 있는지", example = "false")
    val readyToComplete: Boolean,
    val coverage: NaraCollectionCoverageResponse? = null,
)

/**
 * 현재 수집 상태와 optional 목록 증거 판정을 HTTP 응답으로 옮긴다.
 * @receiver application이 같은 snapshot에서 읽은 완료 준비 결과다.
 * @return 목록 외 작업의 coverage는 null이며 기존 필드는 유지한다.
 */
fun NaraCollectionRunOperationReadinessResult.toResponse(): NaraCollectionRunOperationReadinessResponse =
    NaraCollectionRunOperationReadinessResponse(
        collectionRunId = collectionRunId,
        operation = operation,
        sourcePayloadCount = sourcePayloadCount,
        pendingPayloadCount = pendingPayloadCount,
        processedPayloadCount = processedPayloadCount,
        partiallyProcessedPayloadCount = partiallyProcessedPayloadCount,
        failedPayloadCount = failedPayloadCount,
        itemCount = itemCount,
        failedItemCount = failedItemCount,
        targetSummary = targetSummary?.toResponse(),
        bidResultStage = bidResultStage?.toResponse(),
        readyToComplete = readyToComplete,
        coverage = coverage?.toResponse(),
    )

data class NaraCollectionRunBidResultStageResponse(
    val readyToFinalizeDetailTargets: Boolean,
    val detailTargetsFinalized: Boolean,
    val selectedDetailTargetCount: Long?,
    val summary: NaraCollectionRunBidResultPhaseSummaryResponse,
    val detail: NaraCollectionRunBidResultPhaseSummaryResponse,
)

data class NaraCollectionRunBidResultPhaseSummaryResponse(
    val targets: NaraCollectionRunBidResultTargetSummaryResponse,
    val payloads: NaraCollectionRunBidResultPayloadSummaryResponse,
)

data class NaraCollectionRunBidResultTargetSummaryResponse(
    val selectedTargetCount: Long,
    val pendingTargetCount: Long,
    val sourcePayloadReceivedTargetCount: Long,
    val noDataTargetCount: Long,
    val externalCallFailedTargetCount: Long,
    val noticeDeletedTargetCount: Long,
)

data class NaraCollectionRunBidResultPayloadSummaryResponse(
    val sourcePayloadCount: Long,
    val pendingPayloadCount: Long,
    val processedPayloadCount: Long,
    val partiallyProcessedPayloadCount: Long,
    val failedPayloadCount: Long,
)

private fun NaraCollectionRunBidResultStage.toResponse() =
    NaraCollectionRunBidResultStageResponse(
        readyToFinalizeDetailTargets,
        detailTargetsFinalized,
        selectedDetailTargetCount,
        summary.toResponse(),
        detail.toResponse(),
    )

private fun NaraCollectionRunBidResultPhaseSummary.toResponse() =
    NaraCollectionRunBidResultPhaseSummaryResponse(targets.toResponse(), payloads.toResponse())

internal fun NaraCollectionRunBidResultTargetSummary.toResponse() =
    NaraCollectionRunBidResultTargetSummaryResponse(
        selectedTargetCount,
        pendingTargetCount,
        sourcePayloadReceivedTargetCount,
        noDataTargetCount,
        externalCallFailedTargetCount,
        noticeDeletedTargetCount,
    )

private fun NaraCollectionRunBidResultPayloadSummary.toResponse() =
    NaraCollectionRunBidResultPayloadSummaryResponse(
        sourcePayloadCount,
        pendingPayloadCount,
        processedPayloadCount,
        partiallyProcessedPayloadCount,
        failedPayloadCount,
    )

/** 자동 수집 operation의 immutable target snapshot 결과를 외부 호출자에게 전달한다. */
@Schema(description = "자동 수집 대상 결과 집계")
data class NaraCollectionRunTargetSummaryResponse(
    @field:Schema(description = "선택된 snapshot 대상 수", example = "100")
    val selectedTargetCount: Long,
    @field:Schema(description = "성공 원문이 연결된 대상 수", example = "99")
    val sourcePayloadReceivedTargetCount: Long,
    @field:Schema(description = "나라장터 최종 호출 실패가 연결된 대상 수", example = "1")
    val externalCallFailedTargetCount: Long,
    @field:Schema(description = "삭제 공고로 인해 적용하지 않고 종결한 대상 수", example = "0")
    val skippedTargetCount: Long,
    @field:Schema(description = "아직 결과가 연결되지 않은 대상 수", example = "0")
    val missingTargetCount: Long,
)

fun NaraCollectionRunTargetSummary.toResponse(): NaraCollectionRunTargetSummaryResponse =
    NaraCollectionRunTargetSummaryResponse(
        selectedTargetCount = selectedTargetCount,
        sourcePayloadReceivedTargetCount = sourcePayloadReceivedTargetCount,
        externalCallFailedTargetCount = externalCallFailedTargetCount,
        skippedTargetCount = skippedTargetCount,
        missingTargetCount = missingTargetCount,
    )
