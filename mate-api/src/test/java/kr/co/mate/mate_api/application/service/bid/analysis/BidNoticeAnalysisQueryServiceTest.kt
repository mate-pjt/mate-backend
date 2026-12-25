package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidNoticeAnalysisResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidNoticeAnalysisResult.Standing
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidNoticeStandingReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidNoticeStandingReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastOutcomeReadModel
import kr.co.mate.mate_api.application.service.bid.analysis.BidForecastSample.CONDITIONS
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.ACCOUNT_ID
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.BIDDER_ID
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.standing
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal

class BidNoticeAnalysisQueryServiceTest {
    private val standings = FakeStandings()

    @Test
    fun `개찰 전에는 이 회사의 금액을, 끝난 개찰에는 실제로 넣어 본 금액과 결과를 요청한 순서로 알려 준다`() {
        val expected = standing(openingRank = 2, sameAmountCompanyCount = 3)
        standings.latest[OPENED] =
            BidNoticeStandingReadModel(
                forecast = ForecastOutcomeReadModel(BigDecimal("90900000"), expected, companyCount = 4),
                bidder = standing(position = BidAmountPosition.BELOW_MINIMUM, openingRank = null),
            )
        standings.latest[OPENED_WITHOUT_OUTCOME] = BidNoticeStandingReadModel(forecast = null, bidder = standing(openingRank = 1))

        val analyses = service().getAnalyses(ACCOUNT_ID, listOf(UNKNOWN, OPENED, UPCOMING, OPENED_WITHOUT_OUTCOME, OPENED))

        assertThat(analyses.map { it.bidNoticeId }).containsExactly(UNKNOWN, OPENED, UPCOMING, OPENED_WITHOUT_OUTCOME)
        val (unknown, opened, upcoming, withoutOutcome) = analyses
        assertThat(unknown).isEqualTo(BidNoticeAnalysisResult(UNKNOWN, forecast = null, myCompanyResult = null))
        assertThat(opened.forecast)
            .isEqualTo(BidNoticeAnalysisResult.Forecast(BigDecimal("90900000"), Standing(BidAmountPosition.ELIGIBLE, 2, null, 3)))
        assertThat(opened.myCompanyResult).isEqualTo(Standing(BidAmountPosition.BELOW_MINIMUM, null, 1, 1))
        val upcomingForecast = requireNotNull(upcoming.forecast)
        assertThat(upcomingForecast.result).isNull()
        assertThat(upcomingForecast.bidAmount).isBetween(BigDecimal("90814500"), BigDecimal("90850500"))
        assertThat(upcoming.myCompanyResult).isNull()
        assertThat(requireNotNull(withoutOutcome.forecast).result).isNull()
        assertThat(withoutOutcome.myCompanyResult).isEqualTo(Standing(BidAmountPosition.ELIGIBLE, 1, null, 1))
        assertThat(standings.bidderIds).containsExactly(BIDDER_ID)
    }

    @Test
    fun `보여 줄 수 없는 예측은 비우고 소속 회사가 없으면 회사의 결과를 찾지 않는다`() {
        val service = service(similarOpeningCount = 29, hasMembership = false)

        assertThat(service.getAnalyses(ACCOUNT_ID, listOf(UPCOMING)).single().forecast).isNull()
        assertThat(standings.bidderIds).containsExactly(null)
    }

    @Test
    fun `모두 결과가 있는 개찰이면 예측을 읽지 않는다`() {
        val outcome = ForecastOutcomeReadModel(BigDecimal("90900000"), standing(), companyCount = 4)
        standings.latest[OPENED] = BidNoticeStandingReadModel(outcome, bidder = null)
        val forecasts =
            BidForecastReader(
                forecasts = { error("읽지 않는다") },
                conditions = BidPriceConditionReader { error("읽지 않는다") },
                memberships = BidderBidSample.memberships(),
                clock = BidderBidSample.CLOCK,
            )
        val service = BidNoticeAnalysisQueryService(forecasts, standings, BidderBidSample.myCompanyReader(BidderBidSample.FakeBids()))

        val analysis = service.getAnalyses(ACCOUNT_ID, listOf(OPENED)).single()
        assertThat(analysis.forecast?.bidAmount).isEqualByComparingTo("90900000")
    }

    @Test
    fun `공고 ID가 없거나 너무 많거나 양수가 아니면 거절한다`() {
        listOf(emptyList(), (1L..101L).toList(), listOf(1L, 0L)).forEach { ids ->
            val exception = assertThrows<MateException> { service().getAnalyses(ACCOUNT_ID, ids) }
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        assertThat(service().getAnalyses(ACCOUNT_ID, (1L..100L).toList())).hasSize(100)
    }

    private fun service(
        similarOpeningCount: Int = 30,
        hasMembership: Boolean = true,
    ): BidNoticeAnalysisQueryService {
        val notices = listOf(UPCOMING, OPENED, OPENED_WITHOUT_OUTCOME)
        val stored = BidForecastSample.stored(similarOpeningCount = similarOpeningCount)
        return BidNoticeAnalysisQueryService(
            forecasts = BidForecastSample.reader(notices.associateWith { CONDITIONS }, notices.associateWith { stored }, hasMembership),
            standings = standings,
            myCompany = BidderBidSample.myCompanyReader(BidderBidSample.FakeBids(), hasMembership),
        )
    }

    private class FakeStandings : BidNoticeStandingReadPort {
        val latest = mutableMapOf<Long, BidNoticeStandingReadModel>()
        val bidderIds = mutableListOf<Int?>()

        override fun findLatest(
            bidNoticeIds: Collection<Long>,
            bidderId: Int?,
        ): Map<Long, BidNoticeStandingReadModel> = latest.filterKeys { it in bidNoticeIds }.also { bidderIds += bidderId }

        override fun findForecastOutcome(
            bidNoticeId: Long,
            bidResultId: Long,
        ): ForecastOutcomeReadModel? = error("회차 하나만 읽지 않는다")
    }

    private companion object {
        const val UPCOMING = 1L
        const val OPENED = 2L
        const val OPENED_WITHOUT_OUTCOME = 3L
        const val UNKNOWN = 4L
    }
}
