package kr.co.mate.mate_api.adapter.input.web.industry.response

import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestResult
import kr.co.mate.mate_api.domain.industry.entity.enums.IndustrySourcePayloadStatus

/**
 * 업종 마스터 원문 ingest 처리 결과를 Airflow에 돌려주는 response DTO다.
 */
@Schema(description = "업종 마스터 원문 ingest 처리 결과")
@JsonInclude(JsonInclude.Include.ALWAYS)
data class IndustrySourcePayloadIngestResponse(
    @field:Schema(description = "저장된 업종 원문 snapshot ID", example = "12")
    val sourcePayloadId: Long,
    @field:Schema(description = "요청에서 전달한 멱등 키", example = "nara-industry-master:getIndstrytyBaseLawrgltInfoList:2026-07-02")
    val requestKey: String,
    @field:Schema(description = "업종 원문 snapshot 처리 상태", example = "PROCESSED")
    val status: IndustrySourcePayloadStatus,
    @field:Schema(description = "원문에서 확인한 업종 item 수", example = "2916")
    val receivedItemCount: Int,
    @field:Schema(description = "정규화 처리된 업종 item 수", example = "2916")
    val processedItemCount: Int,
    @field:Schema(description = "정규화 실패 item 수", example = "0")
    val failedItemCount: Int,
    @field:Schema(description = "새로 저장된 업종 수", example = "12")
    val insertedCount: Int,
    @field:Schema(description = "갱신된 업종 수", example = "2904")
    val updatedCount: Int,
    @field:Schema(description = "soft-delete 정책으로 건너뛴 업종 수", example = "0")
    val skippedCount: Int,
    @field:Schema(description = "같은 requestKey가 이미 저장되어 있었는지 여부", example = "false")
    val duplicate: Boolean,
    val processingJobId: Long,
    val syncRunId: Long?,
    val pageNo: Int?,
    val relationPublicationStatus: String,
)

/**
 * 내부 처리 집계를 업종 접수 HTTP 응답 필드로 옮긴다.
 * @receiver 최초 접수 또는 현재 시도의 저장된 집계
 * @return 원문·token·오류 자유문을 제외한 직렬화 값
 */
fun IndustrySourcePayloadIngestResult.toResponse(): IndustrySourcePayloadIngestResponse =
    IndustrySourcePayloadIngestResponse(
        sourcePayloadId = sourcePayloadId,
        requestKey = requestKey,
        status = status,
        receivedItemCount = receivedItemCount,
        processedItemCount = processedItemCount,
        failedItemCount = failedItemCount,
        insertedCount = insertedCount,
        updatedCount = updatedCount,
        skippedCount = skippedCount,
        duplicate = duplicate,
        processingJobId = processingJobId,
        syncRunId = syncRunId,
        pageNo = pageNo,
        relationPublicationStatus = relationPublicationStatus,
    )
