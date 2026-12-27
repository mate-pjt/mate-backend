package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastOutcomeStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.Participant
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

        val (sameAsFirstPlace, belowMinimum, secondPlace) = outcomes.saved
        assertThat(sameAsFirstPlace.bidResultId).isEqualTo(1)
        assertThat(sameAsFirstPlace.analyzedAt).isEqualTo(ANALYZED_AT)
        // 1억 원 × 101% × 90%. 실제 1순위와 같은 금액이라 한 곳을 다시 추첨한다.
        assertThat(sameAsFirstPlace.outcome.bidAmount).isEqualByComparingTo("90900000")
        assertThat(sameAsFirstPlace.outcome.bidRate).isEqualByComparingTo("101")
        assertThat(sameAsFirstPlace.outcome.expectedRank).isEqualTo(1)
        assertThat(sameAsFirstPlace.outcome.combinationCount).isEqualTo(364)
        assertThat(sameAsFirstPlace.outcome.sameAmountCompanyCount).isEqualTo(2)
        assertThat(belowMinimum.outcome.position).isEqualTo(BidAmountPosition.BELOW_MINIMUM)
        assertThat(belowMinimum.outcome.belowMinimumOrder).isEqualTo(2)
        assertThat(secondPlace.outcome.bidAmount).isEqualByComparingTo("91800000")
        assertThat(secondPlace.outcome.expectedRank).isEqualTo(2)
    }

    @Test
    fun `개찰 뒤에야 공개된 순공사원가는 투찰금액을 바꾸지 않고 탈락했는지만 가린다`() {
        outcomes.due += listOf(dueOf(COST_PUBLISHED_LATE, "101"), dueOf(COST_PUBLISHED, "101"))

        assertThat(service().scoreDue()).isEqualTo(2)

        val (late, known) = outcomes.saved.map { it.outcome }
        // 순공사원가는 9,400만 원이라 탈락선은 9,400만 원 × 101% × 98%다. 투찰할 때는 하한율만 알아 1억 원 × 101% × 90%를 권했다.
        assertThat(late.bidAmount).isEqualByComparingTo("90900000")
        assertThat(late.position).isEqualTo(BidAmountPosition.BELOW_MINIMUM)
        assertThat(known.bidAmount).isEqualByComparingTo("93041200")
        assertThat(known.expectedRank).isEqualTo(1)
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
    ) = DueForecastOutcomeReadModel(bidNoticeId = 7, bidResultId, BigDecimal(rate), ANALYZED_AT)

    private fun service(): BidForecastScoringService {
        val source =
            BidOpeningSourcePort { _, bidResultId ->
                when (bidResultId) {
                    BROKEN -> error("연결 끊김")
                    NOT_CALCULABLE -> SOURCE.copy(aValue = null)
                    COST_PUBLISHED_LATE -> COST_SOURCE
                    COST_PUBLISHED -> COST_SOURCE.copy(baseConstructionCost = BigDecimal("94000000"))
                    else -> SOURCE
                }
            }
        val reader = BidOpeningAnalysisReader(source, BidNoticeUserPublicationGuard { true })
        return BidForecastScoringService(BidForecastScoringTargetFinder(outcomes), outcomes, reader)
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
        const val COST_PUBLISHED_LATE = 96L
        const val COST_PUBLISHED = 97L
        const val BROKEN = 98L
        const val NOT_CALCULABLE = 99L
        private val ANALYZED_AT = OffsetDateTime.parse("2026-12-25T00:00:00Z")

        /** 예정가격 1억 100만 원의 순공사원가가 9,494만 원인 개찰이다. 그 98%보다 낮게 낸 업체는 탈락했다. */
        private val COST_SOURCE =
            SOURCE.copy(
                plannedConstructionCost = BigDecimal("94940000"),
                participants =
                    listOf(
                        Participant(null, "나", "대표", BigDecimal("90900000"), "순공사원가98%미만"),
                        Participant(1, "다", "대표", BigDecimal("95000000"), "정상"),
                    ),
            )
    }
}
