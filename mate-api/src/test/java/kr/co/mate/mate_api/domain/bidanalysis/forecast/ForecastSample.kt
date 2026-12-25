package kr.co.mate.mate_api.domain.bidanalysis.forecast

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.Duration
import java.time.Instant

/** 예측 테스트가 함께 쓰는 지어낸 공고와 개찰이다. */
internal object ForecastSample {
    /** 2026년 11월 2일 월요일 0시(한국 시각) */
    val MONDAY: Instant = Instant.parse("2026-11-01T15:00:00Z")

    /** 100.7%와 101% 사이가 비어 있어 101% 바로 아래가 가장 유리한 개찰이다. */
    val BID_RATES = doubleArrayOf(99.5, 99.6, 99.7, 101.0, 101.1)

    val CASE =
        BidForecastCase(
            bidType = BidType.CONSTRUCTION,
            reservePriceRange = 3,
            lowerLimitRate = 87.745,
            successfulBidMethod = "적격심사제-추정가격 2억원이상 3억원미만",
            orderingRegionId = 30,
            isLocalRestricted = true,
            industries = "0001,0002",
            regions = "30",
            baseAmount = 200_000_000.0,
            hasAValue = true,
        )

    fun week(count: Int): Duration = Duration.ofDays(7L * count)

    /** 어느 월요일부터 한 주 동안 네 시간마다 열린 개찰일시다. */
    fun openingTimes(week: Int): List<Instant> = (0 until 42).map { MONDAY + week(week) + Duration.ofHours(4L * it) }
}
