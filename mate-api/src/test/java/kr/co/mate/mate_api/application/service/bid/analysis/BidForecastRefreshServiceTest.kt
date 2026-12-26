package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastRefreshResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningAnalysisStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel.BaseAmount
import kr.co.mate.mate_api.application.port.out.bid.analysis.DueBidOpeningReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastNoticeReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastOpeningReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidOpeningAnalysisSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bidanalysis.forecast.ForecastSample
import kr.co.mate.mate_api.domain.bidanalysis.forecast.ForecastSample.CASE
import kr.co.mate.mate_api.domain.bidanalysis.forecast.ForecastSample.MONDAY
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class BidForecastRefreshServiceTest {
    private val saved = mutableListOf<BidForecastSaveCommand>()
    private val source = FakeSource()
    private val conditions = mutableMapOf<Long, BidPriceConditionReadModel>()
    private var whenConditionsRead = {}
    private var waitingCount = 0
    private var now = MONDAY.atOffset(ZoneOffset.UTC).plusDays(28)

    @Test
    fun `예측 없이 지나간 개찰을 채우고 투찰이 끝나지 않은 공고의 예측을 만든다`() {
        source.openings += openings(weeks = 3)
        // 마지막 공고는 재입찰까지 열렸다.
        source.openings += openingOf(FIRST_PAST_NOTICE + 629, ForecastSample.openingTimes(week = 2).last(), bidResultId = 1)
        openNotices(1L..501L)

        val result = service().refresh()

        // 앞의 두 주는 앞선 개찰이 모자라고, 셋째 주에 열린 공고 210건 가운데 한 건은 예측을 채우지 않는다.
        assertThat(result).isEqualTo(BidForecastRefreshResult(backtestCount = 209, forecastCount = 501))
        val (backtests, forecasts) = saved.partition { it.isBacktest }
        assertThat(backtests.map { it.forecast.learnedUntil }.distinct())
            .containsExactly(ForecastSample.openingTimes(week = 1).last().plusSeconds(1))
        assertThat(backtests.map { it.bidNoticeId }).hasSize(209).doesNotContain(SKIPPED_NOTICE).doesNotHaveDuplicates()
        assertThat(forecasts.map { it.bidNoticeId }).containsExactlyElementsOf(1L..501L)
        val forecast = forecasts.first()
        assertThat(forecast.reservePriceRange).isEqualTo(3)
        assertThat(forecast.generatedAt).isEqualTo(now)
        assertThat(forecast.forecast.learnedUntil).isEqualTo(ForecastSample.openingTimes(week = 2).last().plusSeconds(1))
        assertThat(forecast.forecast.companyCount).isEqualTo(5)
        assertThat(source.openedFrom).containsExactly(now.minusDays(180))
    }

    @Test
    fun `새벽 4시까지는 배운 것으로 새 공고만 예측하고 4시가 지나면 다시 배워 모두 고친다`() {
        val service = service()
        source.openings += openings(weeks = 4)
        openNotices(1L..1L)
        service.refresh()

        openNotices(2L..2L)
        val nextDawn = now.plusHours(4)
        now = nextDawn.minusSeconds(1)
        assertThat(service.refresh()).isEqualTo(BidForecastRefreshResult(backtestCount = 0, forecastCount = 1))
        assertThat(saved.last().bidNoticeId).isEqualTo(2)
        assertThat(source.openedFrom).hasSize(1)

        now = nextDawn
        assertThat(service.refresh().forecastCount).isEqualTo(2)
        assertThat(source.openedFrom).hasSize(2)
    }

    @Test
    fun `지난 개찰을 아직 많이 계산하지 못했으면 배우지 않고 기다린다`() {
        val service = service()
        source.openings += openings(weeks = 4)
        openNotices(1L..1L)
        waitingCount = 500

        assertThat(service.refresh()).isEqualTo(BidForecastRefreshResult(0, 0))
        assertThat(source.openedFrom).isEmpty()

        waitingCount = 499
        assertThat(service.refresh().forecastCount).isEqualTo(1)
    }

    @Test
    fun `다시 배울 때가 됐어도 계산할 개찰이 밀려 있으면 전에 배운 것으로 새 공고를 예측한다`() {
        val service = service()
        source.openings += openings(weeks = 4)
        service.refresh()

        now = now.plusDays(1)
        waitingCount = 500
        openNotices(1L..1L)

        assertThat(service.refresh()).isEqualTo(BidForecastRefreshResult(backtestCount = 0, forecastCount = 1))
        assertThat(source.openedFrom).hasSize(1)
    }

    @Test
    fun `배우고 계산하기를 모두 마친 시각을 예측에 남긴다`() {
        source.openings += openings(weeks = 4)
        source.whenRead = { now = now.plusMinutes(1) }
        whenConditionsRead = { now = now.plusSeconds(1) }
        openNotices(1L..2L)

        service().refresh()

        assertThat(saved.filterNot { it.isBacktest }.map { it.generatedAt }).containsExactly(now, now)
    }

    @Test
    fun `비슷한 개찰이 하나도 없는 공고에는 예측하지 못했다고 남긴다`() {
        source.openings += openings(weeks = 4)
        openNotices(1L..2L)
        conditions[2] = CONDITIONS.copy(businessType = BidType.GOODS)

        assertThat(service().refresh().forecastCount).isEqualTo(2)

        assertThat(saved.filterNot { it.isBacktest }.map { it.forecast.isReliable }).containsExactly(true, false)
    }

    @Test
    fun `계산할 값이 모자라거나 예비가격 범위가 드문 공고는 예측하지 않는다`() {
        source.openings += openings(weeks = 4)
        openNotices(1L..7L)
        conditions[1] = CONDITIONS.copy(lowerLimitRate = null)
        conditions[2] = CONDITIONS.copy(baseAmounts = listOf(null))
        conditions[3] = CONDITIONS.copy(baseAmounts = listOf(BASE_AMOUNT.copy(reservePriceRangeEndRate = BigDecimal("2.5"))))
        conditions -= 4
        conditions[5] = CONDITIONS.copy(aValue = null)
        conditions[6] = CONDITIONS.copy(lowerLimitRate = HIGH_LOWER_LIMIT_RATE)

        service().refresh()

        assertThat(saved.filterNot { it.isBacktest }.map { it.bidNoticeId }).containsExactly(7)
    }

    @Test
    fun `예정가격에 따라 1순위를 가리는 규칙이 달라지는 개찰은 배우지 않는다`() {
        // 순공사원가가 기초금액과 같으면 사정률 103%로 투찰한 금액이 낮게 뽑힌 예정가격보다 커진다.
        source.openings += openings(weeks = 4, pureConstructionCost = CASE.baseAmount.toBigDecimal())
        openNotices(1L..1L)

        assertThat(service().refresh()).isEqualTo(BidForecastRefreshResult(backtestCount = 0, forecastCount = 1))
        assertThat(saved.single().forecast.similarOpeningCount).isZero()
    }

    @Test
    fun `배울 개찰이 모자라면 모든 공고에 예측하지 못했다고 남긴다`() {
        source.openings += openings(weeks = 1)
        openNotices(1L..2L)

        assertThat(service().refresh()).isEqualTo(BidForecastRefreshResult(backtestCount = 0, forecastCount = 2))
        assertThat(saved.map { it.forecast.isReliable }).containsExactly(false, false)
    }

    private fun service() =
        BidForecastRefreshService(
            source = source,
            store = { commands -> commands.size.also { saved += commands } },
            openings = WaitingOpenings(),
            conditions =
                BidPriceConditionReader { ids ->
                    whenConditionsRead()
                    conditions.filterKeys { it in ids }
                },
            clock = MovingClock(),
        )

    private fun openNotices(ids: LongRange) {
        source.notices += ids.map { noticeOf(it) }
        ids.associateWithTo(conditions) { CONDITIONS }
    }

    private fun openings(
        weeks: Int,
        pureConstructionCost: BigDecimal? = null,
    ): List<ForecastOpeningReadModel> =
        (0 until weeks)
            .flatMap { ForecastSample.openingTimes(it) }
            .flatMap { openedAt -> List(5) { openedAt } }
            .mapIndexed { index, openedAt -> openingOf(FIRST_PAST_NOTICE + index, openedAt, pureConstructionCost = pureConstructionCost) }

    private fun openingOf(
        noticeId: Long,
        openedAt: Instant,
        bidResultId: Long = noticeId,
        pureConstructionCost: BigDecimal? = null,
    ) = ForecastOpeningReadModel(
        bidResultId = bidResultId,
        openedAt = openedAt.atOffset(ZoneOffset.UTC),
        notice = noticeOf(noticeId),
        bidType = CASE.bidType,
        reservePriceRange = CASE.reservePriceRange,
        lowerLimitRate = CASE.lowerLimitRate.toBigDecimal(),
        baseAmount = CASE.baseAmount.toBigDecimal(),
        aValue = BigDecimal.ONE,
        pureConstructionCost = pureConstructionCost,
        bidRates = ForecastSample.BID_RATES,
        needsForecast = noticeId != SKIPPED_NOTICE,
    )

    private fun noticeOf(id: Long) =
        ForecastNoticeReadModel(
            bidNoticeId = id,
            successfulBidMethod = CASE.successfulBidMethod,
            orderingRegionId = CASE.orderingRegionId,
            isLocalRestricted = CASE.isLocalRestricted,
            industries = CASE.industries,
            regions = CASE.regions,
        )

    private inner class FakeSource : BidForecastSourcePort {
        val openings = mutableListOf<ForecastOpeningReadModel>()
        val notices = mutableListOf<ForecastNoticeReadModel>()

        /** 처음부터 읽기 시작할 때마다의 시작 시각이다. */
        val openedFrom = mutableListOf<OffsetDateTime>()
        var whenRead = {}

        override fun findOpenings(
            openedFrom: OffsetDateTime,
            after: ForecastOpeningReadModel?,
            limit: Int,
        ): List<ForecastOpeningReadModel> {
            if (after == null) this.openedFrom += openedFrom
            whenRead()
            return openings.drop(openings.indexOf(after) + 1).take(limit)
        }

        override fun findDueNotices(
            now: OffsetDateTime,
            generatedBefore: OffsetDateTime,
        ): List<ForecastNoticeReadModel> {
            val fresh = saved.filter { !it.isBacktest && it.generatedAt >= generatedBefore }.map { it.bidNoticeId }.toSet()
            return notices.filter { it.bidNoticeId !in fresh }
        }
    }

    private inner class WaitingOpenings : BidOpeningAnalysisStorePort {
        override fun clearWithdrawn(
            now: OffsetDateTime,
            changedSince: OffsetDateTime?,
        ) = error("개찰을 비우지 않는다")

        override fun findDue(
            now: OffsetDateTime,
            changedSince: OffsetDateTime?,
            limit: Int,
        ): List<DueBidOpeningReadModel> {
            assertThat(changedSince).isNull()
            return List(waitingCount.coerceAtMost(limit)) { WAITING }
        }

        override fun save(command: BidOpeningAnalysisSaveCommand) = error("개찰을 저장하지 않는다")
    }

    private inner class MovingClock : Clock() {
        override fun instant(): Instant = now.toInstant()

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this
    }

    private companion object {
        const val FIRST_PAST_NOTICE = 10_000L

        /** 셋째 주의 첫 개찰 */
        const val SKIPPED_NOTICE = FIRST_PAST_NOTICE + 420

        /** 낮게 뽑힌 예정가격보다 투찰금액이 커지는 낙찰하한율 */
        private val HIGH_LOWER_LIMIT_RATE = BigDecimal("95")
        private val BASE_AMOUNT = BaseAmount(CASE.baseAmount.toBigDecimal(), null, BigDecimal("-3"), BigDecimal("3"))
        private val CONDITIONS =
            BidPriceConditionReadModel(
                businessType = BidType.CONSTRUCTION,
                usesReservePrices = true,
                closesAt = MONDAY.atOffset(ZoneOffset.UTC).plusDays(60),
                estimatedPrice = null,
                lowerLimitRate = CASE.lowerLimitRate.toBigDecimal(),
                aValue = BigDecimal.ONE,
                baseAmounts = listOf(BASE_AMOUNT),
            )
        private val WAITING =
            DueBidOpeningReadModel(
                bidNoticeId = 1,
                bidResultId = 1,
                bidType = BidType.CONSTRUCTION,
                agencyName = "합성시",
                openedAt = MONDAY.atOffset(ZoneOffset.UTC),
                regionName = null,
                sourceUpdatedAt = MONDAY.atOffset(ZoneOffset.UTC),
                sourceVersion = BigDecimal.ONE,
            )
    }
}
