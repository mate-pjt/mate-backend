package kr.co.mate.mate_api.application.port.out.bid.licenselimit.result

/**
 * 면허제한 정규화 DB 쓰기 결과다.
 */
data class BidNoticeLicenseLimitNormalizeResult(
    val sourcePayloadId: Long,
    val itemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val normalizedGroupCount: Int,
    val normalizedRequirementCount: Int,
    val normalizedAllowedIndustryCount: Int,
    val indexedIndustryCount: Int,
)
