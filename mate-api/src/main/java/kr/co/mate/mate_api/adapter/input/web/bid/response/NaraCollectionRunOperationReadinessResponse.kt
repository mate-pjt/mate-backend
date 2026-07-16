package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessResult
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
    @field:Schema(description = "모든 비동기 처리가 끝나 완료 여부를 판단할 수 있는지", example = "false")
    val readyToComplete: Boolean,
)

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
        readyToComplete = readyToComplete,
    )
