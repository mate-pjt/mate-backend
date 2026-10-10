package kr.co.mate.mate_api.application.port.input.industry.sourcepayload

import kr.co.mate.mate_api.domain.industry.entity.enums.IndustrySourcePayloadStatus

/**
 * 업종 원문 접수와 현재 비동기 처리 시도의 결과다.
 */
data class IndustrySourcePayloadIngestResult(
    val sourcePayloadId: Long,
    val requestKey: String,
    val status: IndustrySourcePayloadStatus,
    val receivedItemCount: Int,
    val processedItemCount: Int,
    val failedItemCount: Int,
    val insertedCount: Int,
    val updatedCount: Int,
    val skippedCount: Int,
    val duplicate: Boolean,
    val processingJobId: Long,
    val syncRunId: Long? = null,
    val pageNo: Int? = null,
    val relationPublicationStatus: String = "LEGACY_OBSERVATION_ONLY",
)
