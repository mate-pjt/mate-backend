package kr.co.mate.mate_api.application.port.input.industry.sourcepayload

import kr.co.mate.mate_api.domain.industry.entity.enums.IndustrySourcePayloadStatus

/**
 * 업종 마스터 원문 저장과 즉시 정규화 결과다.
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
)
