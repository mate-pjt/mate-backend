package kr.co.mate.mate_api.application.port.out.bid.licenselimit.result

/** Job 건수와 분리된 최종 ACTIVE 업종 색인 동기화 관측값이다. */
data class BidNoticeLicenseLimitIndustryIndexResult(
    val affectedBidNoticeCount: Int,
    val indexedIndustryCount: Int,
)
