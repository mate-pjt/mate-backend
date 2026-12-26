package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastScorecardResult.Calibration
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastScorecardResult.MonthScore
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastScorecardResult.ScoredOpening
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastScorecardResult.Summary
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastScorecardResult.TypeScore
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastScorecardResult.WeekScore
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastScoreReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningPeriodReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastOutcomeReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastScoreReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.ScoredOpeningReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bidanalysis.FirstPlaceExpectation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

class BidForecastScorecardQueryServiceTest {
    @Test
    fun `나눠 더한 값을 모두 더해 요약한다`() {
        val summary = service(GROUPS).getScorecard().summary

        assertThat(summary).isEqualTo(
            Summary(
                from = LocalDate.parse("2026-11-24"),
                to = LocalDate.parse("2026-12-04"),
                openingCount = 100,
                backtestOpeningCount = 40,
                expectedFirstPlaceCount = BigDecimal("3.0000"),
                averageFirstPlaceCount = BigDecimal("2.0000"),
                averageMultiple = BigDecimal("1.50"),
                firstPlaceCount = 4,
                actualFirstPlaceMultiple = BigDecimal("2.40"),
                companyCountErrorRatio = BigDecimal("1.65"),
                companyCountCoverage = BigDecimal("0.800000"),
            ),
        )
    }

    @Test
    fun `업무마다, 달마다, 주마다, 예측한 확률마다 다시 묶는다`() {
        val scorecard = service(GROUPS).getScorecard()

        assertThat(scorecard.byType).containsExactly(
            TypeScore(BidType.GOODS, 60, BigDecimal("2.00"), belowMinimumShare = share("0.1"), topTenShare = share("0.5")),
            TypeScore(BidType.CONSTRUCTION, 40, BigDecimal("1.00"), belowMinimumShare = share("0.75"), topTenShare = share("0.25")),
        )
        // 11월 30일과 12월 1일은 같은 주지만 달이 다르다. 비율은 실제 1순위보다 유리, 하한선 미달, 10위 안 순서다.
        assertThat(scorecard.byMonth).containsExactly(
            MonthScore(YearMonth.of(2026, 11), 90, BigDecimal("1.33"), share("0.5"), share("0.344444"), share("0.388889")),
            MonthScore(YearMonth.of(2026, 12), 10, BigDecimal("3.00"), share("0.25"), share("0.5"), share("0.5")),
        )
        assertThat(scorecard.byWeek).containsExactly(
            WeekScore(LocalDate.parse("2026-11-23"), 30, BigDecimal("0.50")),
            WeekScore(LocalDate.parse("2026-11-30"), 70, BigDecimal("2.17")),
        )
        assertThat(scorecard.calibration).containsExactly(
            Calibration(BigDecimal.ZERO, BigDecimal("0.01"), 40, count("0.3"), expectedCount = count("1.0"), actualCount = 1),
            Calibration(BigDecimal("0.06"), null, 60, count("3.3"), expectedCount = count("2.0"), actualCount = 3),
        )
    }

    @Test
    fun `최근 개찰의 배율은 참여 업체에 한 곳을 더해 구한다`() {
        val recent = service(GROUPS).getScorecard().recent

        assertThat(recent).containsExactly(
            ScoredOpening(
                bidNoticeId = 7,
                openedOn = LocalDate.parse("2026-12-04"),
                noticeName = "합성 공사",
                companyCount = 49,
                forecastRate = BigDecimal("100.9250"),
                forecastAmount = BigDecimal("90832500"),
                plannedPriceRate = BigDecimal("100.2818"),
                position = BidAmountPosition.ELIGIBLE,
                openingRank = 3,
                sameAmountCompanyCount = 2,
                // 273/1365 ÷ 2 × 50
                averageMultiple = BigDecimal("5.00"),
            ),
        )
    }

    @Test
    fun `실제 1순위가 하나도 없으면 견줄 배율이 없다`() {
        val nothing = FirstPlaceExpectation(0.0, 0.0)
        val withoutActual = GROUPS.map { it.copy(actualExpectation = nothing, actualFirstPlaceCount = 0, betterThanActualCount = 0) }

        val scorecard = service(withoutActual).getScorecard()

        assertThat(scorecard.summary?.actualFirstPlaceMultiple).isNull()
        assertThat(scorecard.byMonth.map { it.betterThanFirstPlaceShare }).containsExactly(null, null)
    }

    @Test
    fun `넣어 본 개찰이 없으면 요약이 없고 목록이 비어 있다`() {
        val scorecard = service(emptyList()).getScorecard()

        assertThat(scorecard.summary).isNull()
        assertThat(listOf(scorecard.byType, scorecard.byMonth, scorecard.byWeek, scorecard.calibration, scorecard.recent))
            .allMatch { it.isEmpty() }
    }

    private fun service(groups: List<ForecastScoreReadModel>) = BidForecastScorecardQueryService(FakeScores(groups), BidderBidSample.CLOCK)

    /** 한국 날짜로 세 달 전 달의 1일 0시부터만 읽는지도 함께 본다. */
    private class FakeScores(
        private val groups: List<ForecastScoreReadModel>,
    ) : BidForecastScoreReadPort {
        override fun summarize(
            openedFrom: OffsetDateTime,
            probabilityEdges: List<BigDecimal>,
        ): List<ForecastScoreReadModel> = groups.takeIf { openedFrom == OPENED_FROM }.orEmpty()

        override fun findCompanyCountErrorRatio(openedFrom: OffsetDateTime): Double? = 1.6532.takeIf { openedFrom == OPENED_FROM }

        override fun findRecent(
            openedFrom: OffsetDateTime,
            limit: Int,
        ): List<ScoredOpeningReadModel> = listOf(RECENT).takeIf { openedFrom == OPENED_FROM && limit == 10 }.orEmpty()
    }

    private companion object {
        private val OPENED_FROM = OffsetDateTime.parse("2026-09-01T00:00:00+09:00")
        private val RECENT =
            ScoredOpeningReadModel(
                bidNoticeId = 7,
                noticeName = "합성 공사",
                // 한국 시각으로 12월 4일이다.
                openedAt = OffsetDateTime.parse("2026-12-03T15:00:00Z"),
                plannedPriceRate = BigDecimal("100.2818"),
                outcome =
                    ForecastOutcomeReadModel(
                        bidAmount = BigDecimal("90832500"),
                        standing =
                            BidderBidSample.standing("100.925", openingRank = 3, combinationCount = 273, sameAmountCompanyCount = 2),
                        companyCount = 49,
                    ),
            )

        private val GROUPS =
            listOf(
                group(BidType.GOODS, "2026-11-30", "2026-11-30", band = 3, openingCount = 60, expected = 2.0, average = 1.0)
                    .copy(predictedCount = 3.3, firstPlaceCount = 3, topTenCount = 30, belowMinimumCount = 6)
                    .copy(actualFirstPlaceCount = 50, betterThanActualCount = 40),
                group(BidType.CONSTRUCTION, "2026-11-24", "2026-11-27", band = 0, openingCount = 30, expected = 0.4, average = 0.8)
                    .copy(predictedCount = 0.2, backtestCount = 30, firstPlaceCount = 1, topTenCount = 5, belowMinimumCount = 25)
                    .copy(actualFirstPlaceCount = 30),
                group(BidType.CONSTRUCTION, "2026-12-01", "2026-12-04", band = 0, openingCount = 10, expected = 0.6, average = 0.2)
                    .copy(predictedCount = 0.1, backtestCount = 10, topTenCount = 5, belowMinimumCount = 5)
                    .copy(actualFirstPlaceCount = 8, betterThanActualCount = 2),
            )

        /** 한 주에 열린 개찰이다. 실제 1순위는 평균의 2.4배였고, 열에 여덟 번 참여 수를 맞혔다. */
        private fun group(
            bidType: BidType,
            firstDay: String,
            lastDay: String,
            band: Int,
            openingCount: Int,
            expected: Double,
            average: Double,
        ): ForecastScoreReadModel {
            val day = LocalDate.parse(firstDay)
            return ForecastScoreReadModel(
                bidType = bidType,
                month = YearMonth.from(day),
                weekStart = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)),
                probabilityBand = band,
                period =
                    BidOpeningPeriodReadModel(
                        OffsetDateTime.parse("${firstDay}T02:00:00Z"),
                        OffsetDateTime.parse("${lastDay}T02:00:00Z"),
                    ),
                openingCount = openingCount,
                backtestCount = 0,
                expectation = FirstPlaceExpectation(expected, average),
                actualExpectation = FirstPlaceExpectation(openingCount * 0.024, openingCount * 0.01),
                actualFirstPlaceCount = 0,
                betterThanActualCount = 0,
                predictedCount = 0.0,
                firstPlaceCount = 0,
                topTenCount = 0,
                belowMinimumCount = 0,
                companyCountInRange = openingCount * 8 / 10,
            )
        }

        private fun share(value: String): BigDecimal = BigDecimal(value).setScale(6)

        private fun count(value: String): BigDecimal = BigDecimal(value).setScale(4)
    }
}
