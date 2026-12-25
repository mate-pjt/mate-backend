package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastOutcomeStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.DueForecastOutcomeReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastOutcomeSaveCommand
import kr.co.mate.mate_api.application.service.bid.analysis.BidOpeningSample.SOURCE
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.OffsetDateTime

class BidForecastScoringServiceTest {
    private val outcomes = FakeOutcomes()

    @Test
    fun `추천한 사정률의 금액을 실제 개찰에 한 곳 더 넣어 본다`() {
        outcomes.due += listOf(dueOf(1, "101"), dueOf(2, "99.9"), dueOf(3, "102"))

        assertThat(service().scoreDue()).isEqualTo(3)

        val (sameAsFirstPlace, belowMinimum, abovePlannedPrice) = outcomes.saved
        assertThat(sameAsFirstPlace.bidResultId).isEqualTo(1)
        assertThat(sameAsFirstPlace.evaluatedAt).isEqualTo(OffsetDateTime.now(BidderBidSample.CLOCK))
        // 1억 원 × 101% × 90%. 실제 1순위와 같은 금액이라 한 곳을 다시 추첨한다.
        assertThat(sameAsFirstPlace.outcome.bidAmount).isEqualByComparingTo("90900000")
        assertThat(sameAsFirstPlace.outcome.bidRate).isEqualByComparingTo("101")
        assertThat(sameAsFirstPlace.outcome.expectedRank).isEqualTo(1)
        assertThat(sameAsFirstPlace.outcome.combinationCount).isEqualTo(364)
        assertThat(sameAsFirstPlace.outcome.sameAmountCompanyCount).isEqualTo(2)
        assertThat(belowMinimum.outcome.position).isEqualTo(BidAmountPosition.BELOW_MINIMUM)
        assertThat(belowMinimum.outcome.belowMinimumOrder).isEqualTo(2)
        assertThat(abovePlannedPrice.outcome.bidAmount).isEqualByComparingTo("91800000")
        assertThat(abovePlannedPrice.outcome.expectedRank).isEqualTo(2)
    }

    @Test
    fun `읽지 못하거나 계산할 수 없게 된 회차가 있어도 나머지는 저장한다`() {
        outcomes.due += listOf(dueOf(BROKEN, "101"), dueOf(NOT_CALCULABLE, "101"), dueOf(1, "101"))

        assertThat(service().scoreDue()).isEqualTo(1)

        assertThat(outcomes.saved.map { it.bidResultId }).containsExactly(1)
    }

    private fun dueOf(
        bidResultId: Long,
        rate: String,
    ) = DueForecastOutcomeReadModel(bidNoticeId = 7, bidResultId = bidResultId, recommendedRate = BigDecimal(rate))

    private fun service(): BidForecastScoringService {
        val source =
            BidOpeningSourcePort { _, bidResultId ->
                when (bidResultId) {
                    BROKEN -> error("연결 끊김")
                    NOT_CALCULABLE -> SOURCE.copy(aValue = null)
                    else -> SOURCE
                }
            }
        val reader = BidOpeningAnalysisReader(source, BidNoticeUserPublicationGuard { true })
        return BidForecastScoringService(outcomes, reader, BidderBidSample.CLOCK)
    }

    private class FakeOutcomes : BidForecastOutcomeStorePort {
        val due = mutableListOf<DueForecastOutcomeReadModel>()
        val saved = mutableListOf<BidForecastOutcomeSaveCommand>()

        override fun findDue(limit: Int): List<DueForecastOutcomeReadModel> = due.take(limit)

        override fun save(command: BidForecastOutcomeSaveCommand) {
            saved += command
        }
    }

    private companion object {
        const val BROKEN = 98L
        const val NOT_CALCULABLE = 99L
    }
}
