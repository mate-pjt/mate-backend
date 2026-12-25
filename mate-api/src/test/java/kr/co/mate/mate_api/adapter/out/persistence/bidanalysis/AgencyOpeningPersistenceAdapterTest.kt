package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.bidanalysis.StoredBidOpeningFixture.Bid
import kr.co.mate.mate_api.application.port.out.bid.analysis.AgencyOpeningReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.AgencyOpeningReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.AgencyReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningFilter
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class AgencyOpeningPersistenceAdapterTest {
    @Autowired
    private lateinit var agencies: AgencyOpeningReadPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: StoredBidOpeningFixture

    @BeforeEach
    fun setUp() {
        fixture = StoredBidOpeningFixture(jdbc)
        fixture.insertAgency(1, "합성시 상수도본부")
        fixture.insertAgency(2, "합성시")
        fixture.insertAgency(3, "다른군 ABC센터")
        for (id in 1..4) fixture.insertBidder(id, "업체 $id")
    }

    @Test
    fun `개찰이 많은 기관부터 이름으로 찾아 요약한다`() {
        fixture.insertOpening(1, OPENED_AT, bids(count = 1), agencyId = 1, plannedPriceRate = 1_000_000)
        fixture.insertOpening(2, OPENED_AT, bids(count = 4), agencyId = 1, plannedPriceRate = 1_000_001)
        fixture.insertOpening(3, OPENED_AT, bids(count = 2), agencyId = 2, bidType = "GOODS")
        fixture.insertOpening(4, OPENED_AT, bids(count = 2), agencyId = 3, isCalculated = false)
        fixture.insertOpening(5, OPENED_AT.minusYears(1), bids(count = 2), agencyId = 3)
        fixture.insertOpening(6, OPENED_AT, bids(count = 2), agencyId = 3)

        val all = agencies.findAgencies(ALL, keyword = null, limit = 10)

        // 100.00005%를 소수 넷째 자리로 반올림한다. 참여 수는 1과 4 중 큰 쪽이 가운데 값이다.
        assertThat(all.first()).isEqualTo(AgencyReadModel(1, "합성시 상수도본부", 2, 4, BigDecimal("100.0001")))
        assertThat(all.map { it.agencyId to it.openingCount }).containsExactly(1 to 2, 2 to 1, 3 to 1)
        assertThat(agencies.findAgencies(ALL, "합성", limit = 1).map { it.agencyId }).containsExactly(1)
        assertThat(agencies.findAgencies(ALL, "abc", limit = 10).map { it.agencyId }).containsExactly(3)
        // 검색어의 %는 아무 글자가 아니라 그 글자다.
        assertThat(agencies.findAgencies(ALL, "합성%", limit = 10)).isEmpty()
        val goods = agencies.findAgencies(ALL.copy(bidType = BidType.GOODS), keyword = null, limit = 10)
        assertThat(goods.map { it.agencyId }).containsExactly(2)
        assertThat(agencies.findAgencyName(2)).isEqualTo("합성시")
        assertThat(agencies.findAgencyName(9)).isNull()
    }

    @Test
    fun `개찰마다 하한선 바로 위 업체를 1순위로 읽는다`() {
        val bids =
            listOf(
                Bid(bidderId = 1, rate = 990_000),
                Bid(bidderId = 2, rate = 1_003_000, openingRank = 1),
                Bid(bidderId = 3, rate = 1_050_000),
            )
        fixture.insertOpening(1, OPENED_AT, bids, belowMinimumCount = 1, abovePlannedPriceCount = 1, agencyId = 1)
        fixture.insertOpening(2, OPENED_AT.minusDays(1), bids, belowMinimumCount = 2, abovePlannedPriceCount = 1, drawnNumbers = null)
        fixture.insertOpening(3, OPENED_AT.plusDays(1), bids(count = 1, bidderId = null), reservePriceRange = null)
        fixture.insertOpening(4, OPENED_AT, bids, agencyId = 2)
        fixture.insertOpening(5, OPENED_AT, bids, agencyId = 1, isCalculated = false)

        val openings = agencies.findOpenings(1, ALL)

        assertThat(openings.map { it.bidNoticeId }).containsExactly(1_002, 1_001, 1_003)
        assertThat(openings[1]).isEqualTo(
            AgencyOpeningReadModel(
                bidNoticeId = 1_001,
                noticeName = "공고 1001",
                openedAt = openings[1].openedAt,
                companyCount = 3,
                plannedPriceRate = BigDecimal("100.2818"),
                reservePriceRange = 3,
                drawnNumbers = listOf(1, 2, 3, 4),
                firstPlaceRate = BigDecimal("100.3000"),
            ),
        )
        assertThat(openings[1].openedAt.toInstant()).isEqualTo(OPENED_AT.toInstant())
        assertThat(openings[0].firstPlaceRate).isNull()
        assertThat(openings[0].drawnNumbers).isEmpty()
        assertThat(openings[2].firstPlaceRate).isEqualTo(BigDecimal("100.0000"))
        assertThat(openings[2].reservePriceRange).isNull()
    }

    @Test
    fun `한 기관에 자주 투찰한 업체와 전체 투찰 수를 센다`() {
        val winner = Bid(bidderId = 1, openingRank = 1, combinationCount = 273)
        fixture.insertOpening(1, OPENED_AT, listOf(winner, Bid(bidderId = 2), Bid(bidderId = null)), agencyId = 1)
        fixture.insertOpening(2, OPENED_AT, listOf(Bid(bidderId = 2, combinationCount = 273, sameAmountCount = 2), Bid(bidderId = 3)))
        fixture.insertOpening(3, OPENED_AT, listOf(winner, Bid(bidderId = 4)), agencyId = 2)

        val bidders = agencies.findBidders(1, ALL, limit = 2)

        assertThat(bidders.bidderCount).isEqualTo(3)
        assertThat(bidders.bidCount).isEqualTo(4)
        assertThat(bidders.regulars.map { it.companyName to it.bidCount }).containsExactly("업체 2" to 2, "업체 1" to 1)
        assertThat(bidders.regulars.map { it.firstPlaceCount }).containsExactly(0, 1)
        // 273/1365 = 0.2를 두 업체가 나눠 갖고, 평균은 1/3 + 1/2이다.
        assertThat(bidders.regulars.first().expectedFirstPlaceCount).isCloseTo(0.1, within(1e-9))
        assertThat(bidders.regulars.first().averageFirstPlaceCount).isCloseTo(5 / 6.0, within(1e-9))
        assertThat(agencies.findBidders(9, ALL, limit = 2).bidCount).isZero()
    }

    @Test
    fun `공동 1순위는 업체마다 세고, 두 번 이상 1순위가 된 업체의 횟수를 따로 센다`() {
        val first = Bid(bidderId = 1, openingRank = 1, sameAmountCount = 2)
        fixture.insertOpening(1, OPENED_AT, listOf(first, first.copy(bidderId = 2)))
        fixture.insertOpening(2, OPENED_AT, listOf(Bid(bidderId = 2, openingRank = 1), Bid(bidderId = 3, openingRank = 2)))

        // 돌려줄 업체 수를 줄여도 합계는 모든 업체로 구한다.
        val bidders = agencies.findBidders(1, ALL, limit = 1)

        assertThat(bidders.regulars.single().firstPlaceCount).isEqualTo(2)
        assertThat(bidders.firstPlaceCount).isEqualTo(3)
        assertThat(bidders.repeatedFirstPlaceCount).isEqualTo(2)
    }

    @Test
    fun `한 기관에 넣은 투찰을 사정률 구간마다 센다`() {
        fixture.insertOpening(1, OPENED_AT, listOf(Bid(1, rate = 969_999), Bid(2, rate = 970_000), Bid(3, rate = 971_000)), agencyId = 1)
        fixture.insertOpening(2, OPENED_AT, listOf(Bid(1, rate = 970_500)), agencyId = 2)

        assertThat(agencies.countBidsByRateBand(1, ALL, listOf(BigDecimal("97.0"), BigDecimal("97.1")))).containsExactly(1, 1, 1)
    }

    private fun bids(
        count: Int,
        bidderId: Int? = 1,
    ) = List(count) { Bid(bidderId?.plus(it), openingRank = it + 1) }

    private companion object {
        private val OPENED_AT = OffsetDateTime.parse("2026-12-01T02:00:00Z")
        private val ALL = BidOpeningFilter(OPENED_AT.minusMonths(3), bidType = null)
    }
}
