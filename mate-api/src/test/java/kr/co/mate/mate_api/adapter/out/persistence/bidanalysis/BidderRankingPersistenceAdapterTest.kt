package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.bidanalysis.StoredBidOpeningFixture.Bid
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderRankingPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderRankingTable
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidderRankingPersistenceAdapterTest {
    @Autowired
    private lateinit var port: BidderRankingPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        val fixture = StoredBidOpeningFixture(jdbc)
        fixture.insertAgency(1, "합성시")
        fixture.insertBidder(STEADY, "꾸준한 곳")
        fixture.insertBidder(WINNER, "자주 이긴 곳")
        fixture.insertBidder(ONCE, "한 번만 낸 곳")
        // 꾸준한 곳은 두 번에 0.2 + 0.4 = 0.6, 자주 이긴 곳은 0.8 + 0.2 = 1.0을 기대하고, 평균은 둘 다 1/2 + 1/4이다.
        fixture.insertOpening(
            id = 1,
            openedAt = FIRST,
            bids = listOf(Bid(STEADY, combinationCount = 273), Bid(WINNER, openingRank = 1, combinationCount = 1092)),
        )
        fixture.insertOpening(
            id = 2,
            openedAt = FIRST.plusDays(1),
            bids =
                listOf(
                    Bid(STEADY, openingRank = 1, combinationCount = 546),
                    Bid(WINNER, openingRank = 2, combinationCount = 273),
                    Bid(ONCE, combinationCount = 546, sameAmountCount = 2),
                    Bid(bidderId = null, combinationCount = 546, sameAmountCount = 2),
                ),
        )
        fixture.insertOpening(
            id = 3,
            openedAt = FIRST.plusDays(2),
            bids = listOf(Bid(ONCE), Bid(STEADY)),
            regionName = "대전광역시",
            isCalculated = false,
        )
        fixture.insertOpening(
            id = 4,
            openedAt = FIRST.plusDays(3),
            bids = listOf(Bid(ONCE, openingRank = 1, combinationCount = 1365)),
            bidType = "GOODS",
        )
    }

    @Test
    fun `투찰을 충분히 한 업체를 1순위 확률이 평균의 몇 배인지로 줄 세운다`() {
        val table = BidderRankingTable(months = 3, BidType.CONSTRUCTION)

        port.replaceAll(mapOf(3 to FIRST), minimumBidCount = 2, limit = 10)

        val (first, second) = port.find(table).also { assertThat(it).hasSize(2) }
        assertThat(first.rank).isEqualTo(1)
        assertThat(first.bidder).isEqualTo(BidderReadModel(WINNER, "자주 이긴 곳", null))
        assertThat(first.bidCount).isEqualTo(2)
        assertThat(first.firstPlaceCount).isEqualTo(1)
        assertThat(first.expectedFirstPlaceCount).isCloseTo(1.0, within(1e-9))
        assertThat(first.averageFirstPlaceCount).isCloseTo(0.75, within(1e-9))
        assertThat(first.period.firstOpenedAt).isEqualTo(FIRST)
        assertThat(first.period.lastOpenedAt).isEqualTo(FIRST.plusDays(1))
        assertThat(second.rank).isEqualTo(2)
        assertThat(second.bidder).isEqualTo(BidderReadModel(STEADY, "꾸준한 곳", "대전광역시"))
        assertThat(second.expectedFirstPlaceCount).isCloseTo(0.6, within(1e-9))
    }

    @Test
    fun `한 번에 기간과 업무마다 따로 세고 동가는 확률을 나눈다`() {
        port.replaceAll(mapOf(3 to FIRST.plusDays(1), 12 to FIRST), minimumBidCount = 1, limit = 10)

        val once = ranking(12, bidType = null).single { it.bidder.bidderId == ONCE }
        // 두 곳이 같은 금액을 낸 0.4를 나눈 0.2에, 혼자 낸 물품 개찰의 1을 더한다.
        assertThat(once.expectedFirstPlaceCount).isCloseTo(1.2, within(1e-9))
        assertThat(once.averageFirstPlaceCount).isCloseTo(1.25, within(1e-9))
        assertThat(once.period.lastOpenedAt).isEqualTo(FIRST.plusDays(3))
        assertThat(ranking(12, BidType.GOODS).map { it.bidder.bidderId to it.bidCount }).containsExactly(ONCE to 1)
        assertThat(ranking(12, BidType.CONSTRUCTION).associate { it.bidder.bidderId to it.bidCount })
            .isEqualTo(mapOf(STEADY to 2, WINNER to 2, ONCE to 1))
        // 짧은 기간은 첫 개찰을 빼고 센다.
        val recent = ranking(3, BidType.CONSTRUCTION)
        assertThat(recent.associate { it.bidder.bidderId to it.bidCount }).isEqualTo(mapOf(STEADY to 1, WINNER to 1, ONCE to 1))
        assertThat(recent.first().period.firstOpenedAt).isEqualTo(FIRST.plusDays(1))
        assertThat(ranking(12, BidType.SERVICE)).isEmpty()
    }

    @Test
    fun `업무마다는 모자라도 합쳐서 충분하면 모든 업무 순위에만 들고 다시 만들면 전의 순위는 없어진다`() {
        port.replaceAll(mapOf(3 to FIRST, 12 to FIRST), minimumBidCount = 2, limit = 10)

        assertThat(ranking(12, bidType = null).map { it.bidder.bidderId }).contains(ONCE)
        assertThat(ranking(12, BidType.CONSTRUCTION).map { it.bidder.bidderId }).doesNotContain(ONCE)
        assertThat(ranking(12, BidType.GOODS)).isEmpty()

        port.replaceAll(mapOf(3 to FIRST.plusDays(1)), minimumBidCount = 1, limit = 1)

        assertThat(ranking(3, BidType.CONSTRUCTION).map { it.bidder.bidderId to it.bidCount }).containsExactly(STEADY to 1)
        assertThat(ranking(12, bidType = null)).isEmpty()
    }

    @Test
    fun `새 순위를 넣다가 실패하면 지운 순위를 되돌린다`() {
        val table = BidderRankingTable(months = 3, BidType.CONSTRUCTION)
        port.replaceAll(mapOf(3 to FIRST), minimumBidCount = 2, limit = 10)
        val before = port.find(table).also { assertThat(it).isNotEmpty() }

        // 이미 있는 줄은 두고 새 줄만 거절하는 제약이다. 앞선 DELETE가 끝난 뒤 INSERT가 실패한다.
        jdbc.execute("ALTER TABLE bid_opening_bidder_rankings ADD CONSTRAINT chk_reject_new_rows CHECK (rank < 1) NOT VALID")
        assertThatThrownBy { port.replaceAll(mapOf(3 to FIRST), minimumBidCount = 2, limit = 10) }
            .isInstanceOf(DataAccessException::class.java)

        assertThat(port.find(table)).isEqualTo(before)
    }

    private fun ranking(
        months: Int,
        bidType: BidType?,
    ) = port.find(BidderRankingTable(months, bidType))

    private companion object {
        const val STEADY = 11
        const val WINNER = 12
        const val ONCE = 13
        private val FIRST = OffsetDateTime.parse("2026-12-01T02:00:00Z")
    }
}
