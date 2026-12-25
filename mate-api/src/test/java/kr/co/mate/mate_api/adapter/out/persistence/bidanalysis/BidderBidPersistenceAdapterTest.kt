package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.bidanalysis.StoredBidOpeningFixture.Bid
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition.ABOVE_PLANNED_PRICE
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition.BELOW_MINIMUM
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition.ELIGIBLE
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningFilter
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidStandingReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderBidReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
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
class BidderBidPersistenceAdapterTest {
    @Autowired
    private lateinit var port: BidderBidReadPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: StoredBidOpeningFixture

    @BeforeEach
    fun setUp() {
        fixture = StoredBidOpeningFixture(jdbc)
        fixture.insertAgency(1, "합성시")
        fixture.insertAgency(2, "합성시 교육청")
        fixture.insertBidder(MINE, "우리")
        fixture.insertBidder(RIVAL, "맞수")
        fixture.insertBidder(OTHER, "가끔")
        // 우리는 하한선 미달 두 곳 중 탈락선에 더 가깝다.
        fixture.insertOpening(
            id = 1,
            openedAt = FIRST,
            bids =
                listOf(
                    Bid(RIVAL, 985_000),
                    Bid(MINE, 989_999, combinationCount = 1001, sameAmountCount = 2),
                    Bid(bidderId = null, 1_003_000, openingRank = 1),
                ),
            belowMinimumCount = 2,
            regionName = "강원특별자치도",
        )
        // 우리가 1순위, 맞수는 2순위, 나머지는 예정가격을 넘었다.
        fixture.insertOpening(
            id = 2,
            openedAt = FIRST.plusDays(1),
            bids =
                listOf(
                    Bid(MINE, 1_000_000, openingRank = 1, combinationCount = 364),
                    Bid(RIVAL, 1_009_999, openingRank = 2),
                    Bid(OTHER, 1_010_000),
                ),
            abovePlannedPriceCount = 1,
            reservePriceRange = null,
            agencyId = 2,
            bidType = "GOODS",
            regionName = "대전광역시",
        )
        fixture.insertOpening(id = 3, openedAt = FIRST.plusDays(2), bids = listOf(Bid(MINE), Bid(OTHER)), isCalculated = false)
        fixture.insertOpening(id = 4, openedAt = FIRST.plusDays(3), bids = listOf(Bid(OTHER, openingRank = 1)))
    }

    @Test
    fun `업체를 ID나 사업자번호로 찾고 지역은 한 시도 업체만 참가한 가장 최근 개찰에서 읽는다`() {
        val mine = BidderReadModel(MINE, "우리", "대전광역시")

        assertThat(port.findBidder(MINE)).isEqualTo(mine)
        assertThat(port.findBidderByBusinessNumber("9999999911")).isEqualTo(mine)
        assertThat(port.findBidder(99)).isNull()
        // 참가 지역이 정정되어 그 개찰의 시도가 지워지면 남은 개찰에서 다시 찾는다.
        jdbc.update("UPDATE bid_opening_analyses SET region_name = NULL WHERE bid_result_id = 2")
        assertThat(port.findBidder(MINE)?.regionName).isEqualTo("강원특별자치도")
        fixture.insertBidder(31, name = null, nameOpenedAt = null)
        assertThat(port.findBidder(31)).isEqualTo(BidderReadModel(31, "업체명 미제공", null))
    }

    @Test
    fun `상호로 찾으면 같은 상호, 앞이 같은 상호, 최근에 투찰한 업체 순서다`() {
        fixture.insertBidder(21, "한빛ENG", nameOpenedAt = FIRST)
        fixture.insertBidder(22, "한빛eng 대전지점", nameOpenedAt = FIRST)
        fixture.insertBidder(23, "(주)한빛Eng", nameOpenedAt = FIRST)
        fixture.insertBidder(24, "주식회사 한빛ENG", nameOpenedAt = FIRST.plusDays(1))
        fixture.insertBidder(25, "100% 한빛", nameOpenedAt = FIRST)

        assertThat(port.findBiddersByName("한빛eng", limit = 10).map { it.bidderId }).containsExactly(21, 22, 24, 23)
        assertThat(port.findBiddersByName("한빛eng", limit = 1).map { it.bidderId }).containsExactly(21)
        // %와 _도 글자 그대로 찾는다.
        assertThat(port.findBiddersByName("0%", limit = 10).map { it.bidderId }).containsExactly(25)
        assertThat(port.findBiddersByName("한_", limit = 10)).isEmpty()
    }

    @Test
    fun `업체마다 기간 안에 참여한 개찰을 계산하지 못한 것까지 센다`() {
        assertThat(port.countBids(listOf(MINE, OTHER, 99), ALL)).isEqualTo(mapOf(MINE to 3, OTHER to 3, 99 to 0))
        // 첫 개찰은 기간에서 1초 벗어나 세지 않는다.
        assertThat(port.countBids(listOf(MINE, OTHER), BidOpeningFilter(FIRST.plusSeconds(1), null)))
            .isEqualTo(mapOf(MINE to 2, OTHER to 3))
        assertThat(port.countBids(listOf(MINE), BidOpeningFilter(FIRST, BidType.GOODS))).isEqualTo(mapOf(MINE to 1))
        assertThat(port.countBids(emptyList(), ALL)).isEmpty()
    }

    @Test
    fun `배열에서의 자리로 한 업체의 결과를 되살려 오래된 개찰부터 돌려준다`() {
        val (missed, first, excluded) = port.findBids(MINE, ALL)

        assertThat(missed.bidNoticeId).isEqualTo(1001)
        assertThat(missed.noticeName).isEqualTo("공고 1001")
        assertThat(missed.agencyName).isEqualTo("합성시")
        assertThat(missed.openedAt).isEqualTo(FIRST)
        assertThat(missed.companyCount).isEqualTo(3)
        assertThat(missed.calculation?.plannedPriceRate).isEqualTo(BigDecimal("100.2818"))
        assertThat(missed.calculation?.mine).isEqualTo(BidStandingReadModel(BigDecimal("98.9999"), BELOW_MINIMUM, null, 1001, 2))
        assertThat(first.agencyId).isEqualTo(2)
        assertThat(first.calculation?.mine).isEqualTo(BidStandingReadModel(BigDecimal("100.0000"), ELIGIBLE, 1, 364, 1))
        assertThat(excluded.bidNoticeId).isEqualTo(1003)
        assertThat(excluded.calculation).isNull()
        val (above) = port.findBids(OTHER, BidOpeningFilter(FIRST, BidType.GOODS))
        assertThat(above.calculation?.mine?.position).isEqualTo(ABOVE_PLANNED_PRICE)
    }

    @Test
    fun `기간과 업무로 개찰을 고르고 계산한 개찰의 첫날과 마지막 날을 알려 준다`() {
        assertThat(port.findBids(MINE, BidOpeningFilter(FIRST.plusSeconds(1), null)).map { it.bidNoticeId }).containsExactly(1002, 1003)
        assertThat(port.findBids(MINE, BidOpeningFilter(FIRST, BidType.GOODS)).map { it.bidNoticeId }).containsExactly(1002)
        val period = port.findPeriod(ALL)
        assertThat(period?.firstOpenedAt).isEqualTo(FIRST)
        assertThat(period?.lastOpenedAt).isEqualTo(FIRST.plusDays(3))
        assertThat(port.findPeriod(BidOpeningFilter(FIRST, BidType.SERVICE))).isNull()
    }

    @Test
    fun `참여한 개찰의 모든 업체를 사정률 구간마다 센다`() {
        val edges = listOf(BigDecimal(99), BigDecimal(100), BigDecimal(101))

        // 98.5, 98.9999 / 없음 / 100, 100.3, 100.9999 / 101
        assertThat(port.countBidsByRateBand(MINE, ALL, edges)).containsExactly(2, 0, 3, 1)
        assertThat(port.countBidsByRateBand(MINE, BidOpeningFilter(FIRST, BidType.GOODS), edges)).containsExactly(0, 0, 2, 1)
    }

    private companion object {
        const val MINE = 11
        const val RIVAL = 12
        const val OTHER = 13
        private val FIRST = OffsetDateTime.parse("2026-12-01T02:00:00Z")
        private val ALL = BidOpeningFilter(FIRST, bidType = null)
    }
}
