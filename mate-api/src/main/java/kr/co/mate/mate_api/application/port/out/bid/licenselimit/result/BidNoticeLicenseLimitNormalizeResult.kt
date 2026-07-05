package kr.co.mate.mate_api.application.port.out.bid.licenselimit.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitSourcePayloadStatus

/**
 * 면허제한 정규화 DB 쓰기 결과다.
 */
data class BidNoticeLicenseLimitNormalizeResult(
    val sourcePayloadId: Long,
    val requestKey: String,
    val status: BidNoticeLicenseLimitSourcePayloadStatus,
    val itemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val normalizedGroupCount: Int,
    val normalizedRequirementCount: Int,
    val normalizedAllowedIndustryCount: Int,
    val indexedIndustryCount: Int,
)
