package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunBidResultCompletionSummary
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteResult
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus

/**
 * 나라장터 수집 실행 작업 완료 처리 결과를 Airflow에 돌려주는 response DTO다.
 */
@Schema(description = "나라장터 수집 실행 작업 완료 처리 결과")
data class NaraCollectionRunOperationCompleteResponse(
    @field:Schema(description = "수집 실행 묶음 ID", example = "101")
    val collectionRunId: Long,
    @field:Schema(description = "수집 실행 묶음 전체 상태", example = "COMPLETED")
    val runStatus: NaraCollectionRunStatus,
    @field:Schema(description = "완료 처리한 작업 이름", example = "LICENSE_LIMIT")
    val operation: NaraCollectionRunOperation,
    @field:Schema(description = "완료 처리한 작업 상태", example = "COMPLETED")
    val operationStatus: NaraCollectionRunOperationStatus,
    @field:Schema(description = "이번 수집 실행에서 기준이 되는 공고 수", example = "1240")
    val totalNoticeCount: Int,
    @field:Schema(description = "면허제한 row가 하나 이상 확인된 공고 수", example = "840")
    val hasRowsCount: Int,
    @field:Schema(description = "이번 수집 범위 응답에서 면허제한 row가 없었던 공고 수", example = "400")
    val noRowsCount: Int,
    @field:Schema(description = "면허제한 원문 JSON 처리 중 실패한 item 수", example = "0")
    val failedCount: Int,
    @field:Schema(description = "자동 BASE_AMOUNT 또는 PURCHASE_ITEM Run의 대상 결과 집계이며 그 외 작업은 null")
    val targetSummary: NaraCollectionRunTargetSummaryResponse?,
    @field:Schema(description = "BID_RESULT 완료 집계이며 그 외 작업은 null")
    val bidResultSummary: NaraCollectionRunBidResultCompletionSummaryResponse?,
    @field:Schema(description = "이미 완료된 작업을 다시 완료 요청했는지 여부", example = "false")
    val duplicate: Boolean,
    val coverage: NaraCollectionCoverageResponse? = null,
)

/**
 * 확정된 완료 상태와 optional 목록 증거 판정을 HTTP 응답으로 옮긴다.
 * @receiver 완료 transaction이 확정한 application 결과다.
 * @return 기존 완료 필드와 목록의 확인·확정 시각을 함께 제공한다.
 */
fun NaraCollectionRunOperationCompleteResult.toResponse(): NaraCollectionRunOperationCompleteResponse =
    NaraCollectionRunOperationCompleteResponse(
        collectionRunId = collectionRunId,
        runStatus = runStatus,
        operation = operation,
        operationStatus = operationStatus,
        totalNoticeCount = totalNoticeCount,
        hasRowsCount = hasRowsCount,
        noRowsCount = noRowsCount,
        failedCount = failedCount,
        targetSummary = targetSummary?.toResponse(),
        bidResultSummary = bidResultSummary?.toResponse(),
        duplicate = duplicate,
        coverage = coverage?.toResponse(),
    )

data class NaraCollectionRunBidResultCompletionSummaryResponse(
    val selectedDetailTargetCount: Long,
    val summaryTargets: NaraCollectionRunBidResultTargetSummaryResponse,
    val detailTargets: NaraCollectionRunBidResultTargetSummaryResponse,
    val sourcePayloadCount: Long,
    val processedPayloadCount: Long,
    val partiallyProcessedPayloadCount: Long,
    val failedPayloadCount: Long,
    val itemCount: Long,
    val failedItemCount: Long,
)

private fun NaraCollectionRunBidResultCompletionSummary.toResponse() =
    NaraCollectionRunBidResultCompletionSummaryResponse(
        selectedDetailTargetCount,
        summaryTargets.toResponse(),
        detailTargets.toResponse(),
        sourcePayloadCount,
        processedPayloadCount,
        partiallyProcessedPayloadCount,
        failedPayloadCount,
        itemCount,
        failedItemCount,
    )
