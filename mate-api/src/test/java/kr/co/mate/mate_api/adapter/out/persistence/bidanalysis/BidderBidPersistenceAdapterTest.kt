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
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderRivalReadModel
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
        jdbc.update(
            """
            INSERT INTO bid_opening_forecast_outcomes
                (bid_result_id, bid_rate, bid_amount, position, opening_rank, below_minimum_order, combination_count, same_amount_count,
                 evaluated_at)
            VALUES (2, 1000500, 1, 'ELIGIBLE', 2, NULL, 273, 1, (SELECT analyzed_at FROM bid_opening_analyses WHERE bid_result_id = 2)),
                   -- 개찰을 다시 계산하기 전에 넣어 본 결과다.
                   (1, 1000500, 1, 'ELIGIBLE', 2, NULL, 273, 1, '2000-01-01T00:00:00Z')
            """,
        )

        val (missed, first, excluded) = port.findBids(MINE, ALL)

        assertThat(missed.bidResultId).isEqualTo(1)
        assertThat(missed.bidNoticeId).isEqualTo(1001)
        assertThat(missed.noticeName).isEqualTo("공고 1001")
        assertThat(missed.agencyName).isEqualTo("합성시")
        assertThat(missed.openedAt).isEqualTo(FIRST)
        assertThat(missed.companyCount).isEqualTo(3)
        assertThat(missed.calculation?.plannedPriceRate).isEqualTo(BigDecimal("100.2818"))
        assertThat(missed.calculation?.reservePriceRange).isEqualTo(3)
        assertThat(missed.calculation?.mine).isEqualTo(BidStandingReadModel(BigDecimal("98.9999"), BELOW_MINIMUM, null, 1, 1001, 2))
        assertThat(missed.calculation?.forecast).isNull()
        assertThat(first.agencyId).isEqualTo(2)
        assertThat(first.calculation?.reservePriceRange).isNull()
        assertThat(first.calculation?.mine).isEqualTo(BidStandingReadModel(BigDecimal("100.0000"), ELIGIBLE, 1, null, 364, 1))
        assertThat(first.calculation?.forecast).isEqualTo(BidStandingReadModel(BigDecimal("100.0500"), ELIGIBLE, 2, null, 273, 1))
        assertThat(excluded.bidResultId).isEqualTo(3)
        assertThat(excluded.calculation).isNull()
        val (above) = port.findBids(OTHER, BidOpeningFilter(FIRST, BidType.GOODS))
        assertThat(above.calculation?.mine?.position).isEqualTo(ABOVE_PLANNED_PRICE)
    }

    @Test
    fun `기간과 업무로 개찰을 고르고 계산한 개찰의 첫날과 마지막 날을 알려 준다`() {
        assertThat(port.findBids(MINE, BidOpeningFilter(FIRST.plusSeconds(1), null)).map { it.bidResultId }).containsExactly(2, 3)
        assertThat(port.findBids(MINE, BidOpeningFilter(FIRST, BidType.GOODS)).map { it.bidResultId }).containsExactly(2)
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

    @Test
    fun `자주 만난 업체와 이 업체가 1순위에 더 가까웠던 횟수를 센다`() {
        assertThat(port.findRivals(MINE, ALL, limit = 5)).containsExactly(
            BidderRivalReadModel(RIVAL, "맞수", metCount = 2, aheadCount = 2),
            BidderRivalReadModel(OTHER, "가끔", metCount = 1, aheadCount = 1),
        )
        assertThat(port.findRivals(RIVAL, ALL, limit = 1)).containsExactly(BidderRivalReadModel(MINE, "우리", metCount = 2, aheadCount = 0))
    }

    @Test
    fun `원본 개찰 결과에서 실제로 낸 금액을 찾고, 계산한 뒤에 바뀐 금액은 알려 주지 않는다`() {
        insertParticipant(resultId = 1, businessNumber = "999-99-99911", amount = "89000000.50")
        insertParticipant(resultId = 1, businessNumber = "9999999912", amount = "88000000")
        insertParticipant(resultId = 2, businessNumber = "9999999911", amount = null)
        insertParticipant(resultId = 3, businessNumber = "9999999911", amount = "0")

        assertThat(port.findBidAmounts(MINE, listOf(1L, 2L, 3L))).containsExactlyEntriesOf(mapOf(1L to BigDecimal("89000000.50")))
        assertThat(port.findBidAmounts(MINE, emptyList())).isEmpty()
        jdbc.update("UPDATE bid_notice_result_participants SET updated_at = updated_at + interval '1 second'")
        assertThat(port.findBidAmounts(MINE, listOf(1L))).isEmpty()
    }

    private fun insertParticipant(
        resultId: Long,
        businessNumber: String,
        amount: String?,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_result_participants
                (bid_result_id, participant_business_no, participant_name, bid_amount, source_row_order, last_source_payload_id,
                 last_target_id, source_operation)
            VALUES (?, ?, '합성', ?::numeric, ?, 1, 1, 'GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT')
            """,
            resultId,
            businessNumber,
            amount,
            businessNumber.takeLast(1).toInt(),
        )
    }

    private companion object {
        const val MINE = 11
        const val RIVAL = 12
        const val OTHER = 13
        private val FIRST = OffsetDateTime.parse("2026-12-01T02:00:00Z")
        private val ALL = BidOpeningFilter(FIRST, bidType = null)
    }
}
