package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel.BaseAmount
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bidanalysis.forecast.RateForecast
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** AI 투찰가를 읽는 서비스 테스트가 함께 쓰는 자료다. */
internal object BidForecastSample {
    val BASE_AMOUNT = BaseAmount(BigDecimal("100000000"), null, BigDecimal("-3"), BigDecimal("3"))
    val CONDITIONS =
        BidPriceConditionReadModel(
            businessType = BidType.CONSTRUCTION,
            usesReservePrices = true,
            closesAt = OffsetDateTime.parse("2026-11-03T01:00:00Z"),
            estimatedPrice = null,
            lowerLimitRate = BigDecimal("90"),
            aValue = BigDecimal.ZERO,
            baseAmounts = listOf(BASE_AMOUNT),
        )

    /** 100.90~100.95% 칸이 가장 유리하고 그 옆 칸과 99.00~99.05% 칸이 그다음이다. 나머지 칸은 모두 같다. */
    fun stored(
        reservePriceRange: Int = 3,
        similarOpeningCount: Int = 30,
    ) = BidForecastReadModel(
        reservePriceRange = reservePriceRange,
        forecast =
            RateForecast(
                recommendedRate = 100.925,
                firstPlaceProbability = 0.05,
                averageProbability = 0.02,
                companyCount = 49,
                companyCountLow = 20,
                companyCountHigh = 120,
                similarOpeningCount = similarOpeningCount,
                firstPlaceChances = DoubleArray(120) { mapOf(78 to 0.05, 79 to 0.03, 40 to 0.04)[it] ?: 0.01 },
                companyShares = DoubleArray(60) { (it + 1) / 1830.0 },
                learnedFrom = Instant.parse("2026-10-19T02:00:00Z"),
                // 한국 시각으로 11월 2일 월요일 0시다.
                learnedUntil = Instant.parse("2026-11-01T15:00:00Z"),
            ),
        generatedAt = OffsetDateTime.parse("2026-11-02T01:00:00Z"),
    )

    /** 공고마다의 조건과 저장된 예측을 고를 수 있는 예측 읽기다. [CONDITIONS]의 투찰 마감 하루 전에 읽는다. */
    fun reader(
        conditions: Map<Long, BidPriceConditionReadModel>,
        stored: Map<Long, BidForecastReadModel>,
        hasMembership: Boolean = true,
    ) = BidForecastReader(
        forecasts = { ids -> stored.filterKeys { it in ids } },
        conditions = BidPriceConditionReader { ids -> conditions.filterKeys { it in ids } },
        memberships = BidderBidSample.memberships(hasMembership),
        clock = Clock.fixed(Instant.parse("2026-11-02T01:00:00Z"), ZoneOffset.UTC),
    )
}
