package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition.BELOW_MINIMUM
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition.ELIGIBLE
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderBidResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderPerformanceResult.Agency
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderPerformanceResult.Bidder
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderPerformanceResult.Forecast
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderPerformanceResult.RateBand
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderPerformanceResult.RateZone
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderPerformanceResult.Rival
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderPerformanceResult.Summary
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningFilter
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.ACCOUNT_ID
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.BIDDER_ID
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.CLOCK
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.FakeBids
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.bid
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.standing
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

class BidderPerformanceQueryServiceTest {
    @Test
    fun `투찰마다의 1순위 확률을 더해 참여 업체 평균과 견준다`() {
        val first = standing(rate = "100.05", openingRank = 1, combinationCount = 364)
        val missed = standing(rate = "98.9999", BELOW_MINIMUM, openingRank = null, combinationCount = 1001, sameAmountCompanyCount = 2)
        val bids =
            FakeBids(
                listOf(
                    bid(1, first, companyCount = 4, forecast = standing(openingRank = 1, combinationCount = 273)),
                    bid(2, missed, companyCount = 2, agencyId = 2),
                    bid(3, mine = null),
                ),
            )

        val performance = service(bids).getBidderPerformance(BIDDER_ID, PERIOD)

        // 364/1365 + 1001/1365/2 = 0.6333, 1/4 + 1/2 = 0.75
        assertThat(performance.summary).isEqualTo(
            Summary(
                openingCount = 2,
                excludedOpeningCount = 1,
                firstPlaceCount = 1,
                expectedFirstPlaceCount = BigDecimal("0.6333"),
                averageFirstPlaceCount = BigDecimal("0.7500"),
                averageMultiple = BigDecimal("0.84"),
                belowMinimumCount = 1,
                medianCompanyCount = 4,
                // AI 투찰가는 네 곳에 한 곳을 더한 다섯 곳의 평균(1/5)과 견준다.
                forecast =
                    Forecast(
                        openingCount = 1,
                        expectedFirstPlaceCount = BigDecimal("0.2000"),
                        averageMultiple = BigDecimal("1.00"),
                        bidderExpectedFirstPlaceCount = BigDecimal("0.2667"),
                    ),
            ),
        )
        assertThat(performance.bidder).isEqualTo(Bidder("개찰 상호", "대전광역시"))
        assertThat(performance.from).isEqualTo(LocalDate.parse("2026-12-02"))
        assertThat(performance.to).isEqualTo(LocalDate.parse("2026-12-03"))
        assertThat(performance.history.map { it.bidNoticeId }).containsExactly(1001, 1002)
        assertThat(performance.history.map { it.forecast })
            .containsExactly(BidderBidResult.Forecast(BigDecimal("100.0000"), ELIGIBLE, openingRank = 1, sameAmountCompanyCount = 1), null)
        assertThat(performance.agencies).containsExactly(
            Agency(2, "기관 2", bidCount = 1, firstPlaceCount = 0, averageMultiple = BigDecimal("0.73")),
            Agency(1, "기관 1", bidCount = 1, firstPlaceCount = 1, averageMultiple = BigDecimal("1.07")),
        )
        assertThat(performance.rivals).containsExactly(Rival(9, "경쟁사", metCount = 2, aheadCount = 1))
    }

    @Test
    fun `사정률을 큰 구간과 잘게 나눈 구간으로 나눠 다른 업체와 예정가격 비율에 견준다`() {
        val missed = standing(rate = "98.9999", BELOW_MINIMUM, openingRank = null, combinationCount = 1001, sameAmountCompanyCount = 2)
        val eligible = standing(rate = "100.05", combinationCount = 364)
        val bids = listOf(bid(1, eligible), bid(2, missed, companyCount = 2, reservePriceRange = 2))

        val performance = service(FakeBids(bids)).getBidderPerformance(BIDDER_ID, PERIOD)

        assertThat(performance.rateBands).containsExactly(
            RateBand(null, BigDecimal(99), bidCount = 1, share("0.2"), BigDecimal("0.73"), belowMinimumCount = 1),
            RateBand(BigDecimal(99), BigDecimal(100), bidCount = 0, share("0.3"), averageMultiple = null, belowMinimumCount = 0),
            RateBand(BigDecimal(100), BigDecimal(101), bidCount = 1, share("0.4"), BigDecimal("1.07"), belowMinimumCount = 0),
            RateBand(BigDecimal(101), null, bidCount = 0, share("0.1"), averageMultiple = null, belowMinimumCount = 0),
        )
        assertThat(performance.rateZones.filter { it.bidShare.signum() > 0 }.map { it.fromRate to it.bidShare })
            .containsExactly(BigDecimal("98.9") to share("0.5"), BigDecimal("100.0") to share("0.5"))
        assertThat(performance.rateZones.sumOf { it.plannedPriceShare }.toDouble()).isBetween(0.9999, 1.0001)
        // ±3%에서만 나올 수 있는 낮은 구간도 들어 있다.
        assertThat(performance.rateZones.first().fromRate).isEqualTo(BigDecimal("97.6"))
    }

    @Test
    fun `예정가격이 나올 수 없는 구간에 넣은 투찰도 끊기지 않게 잇고, 표시 범위를 벗어난 투찰은 큰 구간에서만 센다`() {
        // ±2%의 예정가격은 98.4%보다 낮거나 101.6%보다 높을 수 없다.
        val rates = listOf("96.9999", "97", "102.9999", "103")
        val bids = rates.mapIndexed { index, rate -> bid(index + 1L, standing(rate), reservePriceRange = 2) }

        val performance = service(FakeBids(bids)).getBidderPerformance(BIDDER_ID, PERIOD)

        val zones = performance.rateZones
        assertThat(zones.map { it.fromRate }).isEqualTo((970L..1029L).map { BigDecimal.valueOf(it, 1) })
        assertThat(zones.first()).isEqualTo(RateZone(BigDecimal("97.0"), plannedPriceShare = share("0"), bidShare = share("0.25")))
        assertThat(zones.last()).isEqualTo(RateZone(BigDecimal("102.9"), plannedPriceShare = share("0"), bidShare = share("0.25")))
        assertThat(performance.rateBands.map { it.bidCount }).containsExactly(2, 0, 0, 2)
    }

    @Test
    fun `예비가격 범위를 모르는 개찰만 있으면 예정가격 분포를 만들지 않는다`() {
        val performance = service(FakeBids(listOf(bid(1, reservePriceRange = null)))).getBidderPerformance(BIDDER_ID, PERIOD)

        assertThat(performance.rateZones).isEmpty()
        assertThat(performance.summary?.openingCount).isEqualTo(1)
    }

    @Test
    fun `최근 백 건과 많이 투찰한 발주기관 다섯 곳만 돌려준다`() {
        val many = (1L..130L).map { bid(it, agencyId = (it % 6).toInt(), openedAt = BidderBidSample.OPENED_AT.plusMinutes(it)) }

        val performance = service(FakeBids(many)).getBidderPerformance(BIDDER_ID, PERIOD)

        assertThat(performance.history.map { it.bidNoticeId }).isEqualTo((1031L..1130L).toList())
        assertThat(performance.agencies.map { it.agencyId }).containsExactly(4, 3, 2, 1, 0)
    }

    @Test
    fun `우리 회사는 등록한 상호로 보여 주고 투찰한 적이 없으면 요약이 없다`() {
        val withoutBids = service(FakeBids(hasBidder = false)).getMyCompanyPerformance(ACCOUNT_ID, PERIOD)
        val withBids = service(FakeBids(listOf(bid(1)))).getMyCompanyPerformance(ACCOUNT_ID, PERIOD)
        val onlyExcluded = service(FakeBids(listOf(bid(1, mine = null)))).getMyCompanyPerformance(ACCOUNT_ID, PERIOD)

        assertThat(withoutBids.bidder).isEqualTo(Bidder("등록 상호", null))
        assertThat(withoutBids.summary).isNull()
        assertThat(withoutBids.from).isEqualTo(LocalDate.parse("2026-09-25"))
        assertThat(withoutBids.to).isEqualTo(LocalDate.parse("2026-12-25"))
        assertThat(withBids.bidder).isEqualTo(Bidder("등록 상호", "대전광역시"))
        assertThat(withBids.summary?.openingCount).isEqualTo(1)
        assertThat(onlyExcluded.summary).isNull()
    }

    @Test
    fun `소속된 회사가 없으면 업체도 요약도 없다`() {
        val performance = service(FakeBids(listOf(bid(1))), hasMembership = false).getMyCompanyPerformance(ACCOUNT_ID, PERIOD)

        assertThat(performance.bidder).isNull()
        assertThat(performance.summary).isNull()
        assertThat(performance.rateBands).isEmpty()
    }

    @Test
    fun `기간은 한국 날짜로 몇 달 전 0시부터 센다`() {
        val bids = FakeBids(listOf(bid(1)))

        service(bids).getBidderPerformance(BIDDER_ID, BidAnalysisPeriodQuery(months = 6, BidType.GOODS))

        assertThat(bids.filters).containsExactly(BidOpeningFilter(OffsetDateTime.parse("2026-06-25T00:00:00+09:00"), BidType.GOODS))
    }

    @Test
    fun `정하지 않은 기간과 양수가 아닌 업체 ID는 자료를 읽기 전에 거절하고, 없는 업체는 찾을 수 없다고 알린다`() {
        val bids = FakeBids()
        val service = service(bids)
        val wrongPeriod = PERIOD.copy(months = 4)
        val rejected =
            listOf(
                { service.getMyCompanyPerformance(ACCOUNT_ID, wrongPeriod) },
                { service.getBidderPerformance(UNKNOWN_BIDDER_ID, wrongPeriod) },
                { service.getBidderPerformance(bidderId = 0, PERIOD) },
                { service.getBidderPerformance(bidderId = -1, PERIOD) },
            ).map { assertThrows<MateException> { it() }.errorCode }

        assertThat(rejected).containsOnly(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(bids.hasLookedUpBidder).isFalse()
        val unknown = assertThrows<MateException> { service.getBidderPerformance(UNKNOWN_BIDDER_ID, PERIOD) }
        assertThat(unknown.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
    }

    private fun service(
        bids: FakeBids,
        hasMembership: Boolean = true,
    ) = BidderPerformanceQueryService(bids, BidderBidSample.myCompanyReader(bids, hasMembership), CLOCK)

    private fun share(value: String): BigDecimal = BigDecimal(value).setScale(6)

    private companion object {
        const val UNKNOWN_BIDDER_ID = 8
        private val PERIOD = BidAnalysisPeriodQuery(months = 3, bidType = null)
    }
}
