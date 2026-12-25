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

        port.replace(table, FIRST, minimumBidCount = 2, limit = 10)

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
    fun `동가는 확률을 나누고 기간과 업무가 다른 순위표는 건드리지 않는다`() {
        val all = BidderRankingTable(months = 3, bidType = null)
        val goods = BidderRankingTable(months = 12, BidType.GOODS)
        port.replace(all, FIRST, minimumBidCount = 1, limit = 10)
        port.replace(goods, FIRST, minimumBidCount = 1, limit = 10)

        val once = port.find(all).single { it.bidder.bidderId == ONCE }
        // 두 곳이 같은 금액을 낸 0.4를 나눈 0.2에, 혼자 낸 물품 개찰의 1을 더한다.
        assertThat(once.expectedFirstPlaceCount).isCloseTo(1.2, within(1e-9))
        assertThat(once.averageFirstPlaceCount).isCloseTo(1.25, within(1e-9))
        assertThat(port.find(goods).map { it.bidder.bidderId }).containsExactly(ONCE)

        port.replace(all, FIRST.plusDays(1), minimumBidCount = 1, limit = 1)

        assertThat(port.find(all).map { it.bidder.bidderId to it.bidCount }).containsExactly(STEADY to 1)
        assertThat(port.find(goods)).hasSize(1)
        assertThat(port.find(BidderRankingTable(months = 6, bidType = null))).isEmpty()
    }

    @Test
    fun `새 순위를 넣다가 실패하면 지운 순위를 되돌린다`() {
        val table = BidderRankingTable(months = 3, BidType.CONSTRUCTION)
        port.replace(table, FIRST, minimumBidCount = 2, limit = 10)
        val before = port.find(table).also { assertThat(it).isNotEmpty() }

        // LIMIT이 음수면 PostgreSQL이 INSERT를 거절한다. 앞선 DELETE는 이미 끝난 뒤다.
        assertThatThrownBy { port.replace(table, FIRST, minimumBidCount = 2, limit = -1) }.isInstanceOf(DataAccessException::class.java)

        assertThat(port.find(table)).isEqualTo(before)
    }

    private companion object {
        const val STEADY = 11
        const val WINNER = 12
        const val ONCE = 13
        private val FIRST = OffsetDateTime.parse("2026-12-01T02:00:00Z")
    }
}
