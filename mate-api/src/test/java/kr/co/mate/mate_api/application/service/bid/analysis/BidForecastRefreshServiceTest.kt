package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningAnalysisStorePort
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
    private var waitingCount = 0
    private var now = MONDAY.atOffset(ZoneOffset.UTC).plusDays(28)

    @Test
    fun `예측 없이 지나간 개찰을 그 주가 시작하기 전까지의 자료로 채운다`() {
        source.openings += openings(weeks = 3)
        // 마지막 공고는 재입찰까지 열렸다.
        source.openings += openingOf(FIRST_NOTICE + 629, ForecastSample.openingTimes(week = 2).last(), bidResultId = 1)

        val forecastCount = service().refresh()

        // 앞의 두 주는 앞선 개찰이 모자라고, 셋째 주에 열린 공고 210건 가운데 한 건은 예측을 채우지 않는다.
        assertThat(forecastCount).isEqualTo(209)
        assertThat(saved.map { it.forecast.learnedUntil }.distinct())
            .containsExactly(ForecastSample.openingTimes(week = 1).last().plusSeconds(1))
        assertThat(saved.map { it.bidNoticeId }).hasSize(209).doesNotContain(SKIPPED_NOTICE).doesNotHaveDuplicates()
        val forecast = saved.first()
        assertThat(forecast.reservePriceRange).isEqualTo(3)
        assertThat(forecast.generatedAt).isEqualTo(now)
        assertThat(forecast.forecast.companyCount).isEqualTo(5)
        assertThat(source.openedFrom).containsExactly(now.minusDays(180))
    }

    @Test
    fun `하루가 지나야 다시 배운다`() {
        val service = service()
        source.openings += openings(weeks = 4)
        service.refresh()

        now = now.plusDays(1).minusSeconds(1)
        assertThat(service.refresh()).isZero()
        assertThat(source.openedFrom).hasSize(1)

        now = now.plusSeconds(1)
        service.refresh()
        assertThat(source.openedFrom).hasSize(2)
    }

    @Test
    fun `지난 개찰을 아직 많이 계산하지 못했으면 배우지 않고 기다린다`() {
        val service = service()
        source.openings += openings(weeks = 4)
        waitingCount = 500

        assertThat(service.refresh()).isZero()
        assertThat(source.openedFrom).isEmpty()

        waitingCount = 499
        assertThat(service.refresh()).isPositive()
    }

    @Test
    fun `배울 개찰이 모자라면 아무 예측도 만들지 않는다`() {
        source.openings += openings(weeks = 1)

        assertThat(service().refresh()).isZero()
        assertThat(saved).isEmpty()
    }

    private fun service() =
        BidForecastRefreshService(
            source = source,
            store = { saved += it },
            openings = WaitingOpenings(),
            clock = MovingClock(),
        )

    private fun openings(weeks: Int): List<ForecastOpeningReadModel> =
        (0 until weeks)
            .flatMap { ForecastSample.openingTimes(it) }
            .flatMap { openedAt -> List(5) { openedAt } }
            .mapIndexed { index, openedAt -> openingOf(FIRST_NOTICE + index, openedAt) }

    private fun openingOf(
        noticeId: Long,
        openedAt: Instant,
        bidResultId: Long = noticeId,
    ) = ForecastOpeningReadModel(
        bidResultId = bidResultId,
        openedAt = openedAt.atOffset(ZoneOffset.UTC),
        notice =
            ForecastNoticeReadModel(
                bidNoticeId = noticeId,
                successfulBidMethod = CASE.successfulBidMethod,
                orderingRegionId = CASE.orderingRegionId,
                isLocalRestricted = CASE.isLocalRestricted,
                industries = CASE.industries,
                regions = CASE.regions,
            ),
        bidType = CASE.bidType,
        reservePriceRange = CASE.reservePriceRange,
        lowerLimitRate = CASE.lowerLimitRate.toBigDecimal(),
        baseAmount = CASE.baseAmount.toBigDecimal(),
        aValue = BigDecimal.ONE,
        bidRates = ForecastSample.BID_RATES,
        needsForecast = noticeId != SKIPPED_NOTICE,
    )

    private inner class FakeSource : BidForecastSourcePort {
        val openings = mutableListOf<ForecastOpeningReadModel>()

        /** 처음부터 읽기 시작할 때마다의 시작 시각이다. */
        val openedFrom = mutableListOf<OffsetDateTime>()

        override fun findOpenings(
            openedFrom: OffsetDateTime,
            after: ForecastOpeningReadModel?,
            limit: Int,
        ): List<ForecastOpeningReadModel> {
            if (after == null) this.openedFrom += openedFrom
            return openings.drop(openings.indexOf(after) + 1).take(limit)
        }
    }

    private inner class WaitingOpenings : BidOpeningAnalysisStorePort {
        override fun clearWithdrawn(now: OffsetDateTime) = error("개찰을 비우지 않는다")

        override fun findDue(
            now: OffsetDateTime,
            limit: Int,
        ): List<DueBidOpeningReadModel> = List(waitingCount.coerceAtMost(limit)) { WAITING }

        override fun save(command: BidOpeningAnalysisSaveCommand) = error("개찰을 저장하지 않는다")
    }

    private inner class MovingClock : Clock() {
        override fun instant(): Instant = now.toInstant()

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this
    }

    private companion object {
        const val FIRST_NOTICE = 10_000L

        /** 셋째 주의 첫 개찰 */
        const val SKIPPED_NOTICE = FIRST_NOTICE + 420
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
