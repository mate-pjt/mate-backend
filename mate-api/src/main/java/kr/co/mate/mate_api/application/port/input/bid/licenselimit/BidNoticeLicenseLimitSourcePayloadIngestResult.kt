package kr.co.mate.mate_api.application.port.input.bid.licenselimit

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitSourcePayloadStatus

/**
 * 면허제한 원문 저장과 즉시 정규화 결과다.
 */
data class BidNoticeLicenseLimitSourcePayloadIngestResult(
    val sourcePayloadId: Long,
    val requestKey: String,
    val status: BidNoticeLicenseLimitSourcePayloadStatus,
    val receivedItemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val normalizedGroupCount: Int,
    val normalizedRequirementCount: Int,
    val normalizedAllowedIndustryCount: Int,
    val indexedIndustryCount: Int,
    val duplicate: Boolean,
)
