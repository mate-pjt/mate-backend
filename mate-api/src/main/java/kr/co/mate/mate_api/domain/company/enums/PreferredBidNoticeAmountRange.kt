package kr.co.mate.mate_api.domain.company.enums

/** 회사가 탐색하려는 입찰공고 추정가격의 고정 금액 구간이다. */
enum class PreferredBidNoticeAmountRange(
    val minimumInclusive: Long?,
    val maximumExclusive: Long?,
) {
    BELOW_100_MILLION(null, 100_000_000L),
    FROM_100_MILLION_TO_500_MILLION(100_000_000L, 500_000_000L),
    FROM_500_MILLION_TO_1_BILLION(500_000_000L, 1_000_000_000L),
    FROM_1_BILLION_TO_5_BILLION(1_000_000_000L, 5_000_000_000L),
    AT_LEAST_5_BILLION(5_000_000_000L, null),
    ANY(null, null),
}
