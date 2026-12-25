package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningPeriodReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderRankingPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderRankingTable
import kr.co.mate.mate_api.application.port.out.bid.analysis.RankedBidderReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

class BidderRankingServiceTest {
    private val rankings = FakeRankings()
    private val service = BidderRankingService(rankings, BidderBidSample.CLOCK)

    @Test
    fun `만들어 둔 순위를 소수 자리에 맞춰 보여 준다`() {
        rankings.stored[BidderRankingTable(6, BidType.GOODS)] = listOf(ranked(1), ranked(2))

        val result = service.getRanking(BidAnalysisPeriodQuery(6, BidType.GOODS))

        assertThat(result.from).isEqualTo(LocalDate.parse("2026-10-19"))
        assertThat(result.to).isEqualTo(LocalDate.parse("2026-12-04"))
        assertThat(result.minimumBidCount).isEqualTo(100)
        assertThat(result.bidders.map { it.rank }).containsExactly(1, 2)
        val first = result.bidders.first()
        assertThat(first.bidderId).isEqualTo(BidderBidSample.BIDDER_ID)
        assertThat(first.companyName).isEqualTo("개찰 상호")
        assertThat(first.mainRegion).isEqualTo("대전광역시")
        assertThat(first.bidCount).isEqualTo(120)
        assertThat(first.firstPlaceCount).isEqualTo(3)
        assertThat(first.expectedFirstPlaceCount).isEqualTo(BigDecimal("2.6667"))
        assertThat(first.averageFirstPlaceCount).isEqualTo(BigDecimal("1.6000"))
        assertThat(first.averageMultiple).isEqualTo(BigDecimal("1.67"))
    }

    @Test
    fun `아직 만들지 않은 순위는 고른 기간과 빈 목록이다`() {
        val result = service.getRanking(BidAnalysisPeriodQuery(3, bidType = null))

        assertThat(result.from).isEqualTo(LocalDate.parse("2026-09-25"))
        assertThat(result.to).isEqualTo(LocalDate.parse("2026-12-25"))
        assertThat(result.bidders).isEmpty()
        assertThrows<MateException> { service.getRanking(BidAnalysisPeriodQuery(4, bidType = null)) }
    }

    @Test
    fun `기간 셋과 모든 업무를 합친 순위까지 넷을 곱한 열두 개를 다시 만든다`() {
        service.refresh()

        assertThat(rankings.replaced).hasSize(12)
        val tables = rankings.replaced.keys
        assertThat(tables.map { it.months }.distinct()).containsExactlyInAnyOrder(3, 6, 12)
        assertThat(tables.map { it.bidType }.distinct()).containsExactlyInAnyOrder(*BidType.entries.toTypedArray(), null)
        // 한국 시각으로 열두 달 전 같은 날 0시부터 센다.
        assertThat(rankings.replaced[BidderRankingTable(12, null)]).isEqualTo(OffsetDateTime.parse("2025-12-25T00:00:00+09:00"))
    }

    private fun ranked(rank: Int) =
        RankedBidderReadModel(
            rank = rank,
            bidder = BidderBidSample.BIDDER,
            bidCount = 120,
            firstPlaceCount = 3,
            expectedFirstPlaceCount = 8.0 / 3,
            averageFirstPlaceCount = 1.6,
            period = BidOpeningPeriodReadModel(OffsetDateTime.parse("2026-10-18T15:00:00Z"), OffsetDateTime.parse("2026-12-04T02:00:00Z")),
        )

    private class FakeRankings : BidderRankingPort {
        val stored = mutableMapOf<BidderRankingTable, List<RankedBidderReadModel>>()
        val replaced = mutableMapOf<BidderRankingTable, OffsetDateTime>()

        override fun replace(
            table: BidderRankingTable,
            openedFrom: OffsetDateTime,
            minimumBidCount: Int,
            limit: Int,
        ) {
            assertThat(minimumBidCount to limit).isEqualTo(100 to 100)
            replaced[table] = openedFrom
        }

        override fun find(table: BidderRankingTable): List<RankedBidderReadModel> = stored[table].orEmpty()
    }
}
