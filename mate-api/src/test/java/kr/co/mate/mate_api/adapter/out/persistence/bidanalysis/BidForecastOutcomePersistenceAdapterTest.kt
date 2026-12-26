package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.bidanalysis.StoredBidOpeningFixture.Bid
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountOutcomeResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastOutcomeStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidNoticeStandingReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidStandingReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastOutcomeSaveCommand
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidForecastOutcomePersistenceAdapterTest {
    @Autowired
    private lateinit var store: BidForecastOutcomeStorePort

    @Autowired
    private lateinit var standings: BidNoticeStandingReadPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: StoredBidOpeningFixture

    @BeforeEach
    fun setUp() {
        fixture = StoredBidOpeningFixture(jdbc)
        fixture.insertAgency(1, "합성시")
        fixture.insertBidder(BIDDER, "우리")
    }

    @Test
    fun `보여 준 예측이 있고 아직 넣어 보지 않았거나 다시 계산한 개찰을 최근 것부터 찾는다`() {
        insertOpening(id = 1, daysAgo = 3)
        insertOpening(id = 2, daysAgo = 1)
        insertOpening(id = 3, daysAgo = 2)
        insertOpening(id = 4, daysAgo = 1, forecastRange = 2)
        insertOpening(id = 5, daysAgo = 1, similarOpeningCount = 29)
        insertOpening(id = 6, daysAgo = 1, isCalculated = false)
        insertOpening(id = 7, daysAgo = 1)
        fixture.insertOpening(id = 8, openedAt = NOW, bids = BIDS)
        store.save(BidForecastOutcomeSaveCommand(3, ELIGIBLE, analyzedAt = NOW.minusDays(3)))
        store.save(BidForecastOutcomeSaveCommand(7, ELIGIBLE, analyzedAt = NOW.minusDays(1)))

        assertThat(store.findDue(limit = 10).map { it.bidResultId }).containsExactly(2, 3, 1)
        val latest = store.findDue(limit = 1).single()
        assertThat(latest.bidNoticeId).isEqualTo(1_002)
        assertThat(latest.recommendedRate).isEqualTo(BigDecimal("100.9250"))
        assertThat(latest.analyzedAt).isEqualTo(NOW.minusDays(1))
    }

    @Test
    fun `채점했거나 채점할 수 없는 개찰은 한 시간 뒤 차례에서 빠지고, 개찰이나 예측이 다시 저장되면 돌아온다`() {
        insertOpening(id = 1, daysAgo = 1)
        insertOpening(id = 2, daysAgo = 1, isCalculated = false)
        fixture.insertOpening(id = 3, openedAt = NOW, bids = BIDS)
        assertThat(queued()).containsExactly(1, 3)

        store.save(BidForecastOutcomeSaveCommand(1, ELIGIBLE, store.findDue(limit = 10).single().analyzedAt))
        assertThat(store.findDue(limit = 10)).isEmpty()
        // 개찰과 동시에 저장하던 예측이 늦게 끝날 수 있어 바로 빼지 않는다.
        assertThat(queued()).containsExactly(1, 3)

        jdbc.update("UPDATE bid_forecast_scoring_queue SET queued_at = queued_at - INTERVAL '61 minutes'")
        assertThat(store.findDue(limit = 10)).isEmpty()
        assertThat(queued()).isEmpty()

        recalculate(analyzedAt = NOW, reservePriceRange = 3)
        fixture.insertForecast(1_003)
        assertThat(store.findDue(limit = 10).map { it.bidResultId }).containsExactly(3, 1)
    }

    @Test
    fun `차례 표를 만들 때 예측이 있고 지금 계산으로 채점하지 않은 개찰만 넣는다`() {
        insertOpening(id = 1, daysAgo = 1)
        insertOpening(id = 2, daysAgo = 1)
        insertOpening(id = 3, daysAgo = 1)
        insertOpening(id = 4, daysAgo = 1, isCalculated = false)
        fixture.insertOpening(id = 5, openedAt = NOW, bids = BIDS)
        store.save(BidForecastOutcomeSaveCommand(2, ELIGIBLE, analyzedAt = NOW.minusDays(1)))
        store.save(BidForecastOutcomeSaveCommand(3, ELIGIBLE, analyzedAt = NOW.minusDays(2)))
        jdbc.update("DELETE FROM bid_forecast_scoring_queue")

        val migration = ClassPathResource("db/migration/V175__bid_forecast_scoring_queue.sql").getContentAsString(Charsets.UTF_8)
        val firstFill = migration.substring(migration.lastIndexOf("INSERT INTO bid_forecast_scoring_queue"))
        jdbc.update(firstFill)

        assertThat(queued()).containsExactly(1, 3)
    }

    @Test
    fun `첫 개찰 뒤의 자료까지 배운 예측은 다시 입찰한 개찰에만 넣어 본다`() {
        fixture.insertOpening(id = 1, openedAt = NOW.minusDays(7), bids = BIDS)
        insertRebid(id = 2)
        fixture.insertForecast(1_001, learnedUntil = NOW)

        assertThat(store.findDue(limit = 10).map { it.bidResultId }).containsExactly(2)
    }

    @Test
    fun `투찰 마감 뒤에 열린 개찰까지 배운 예측은 넣어 보지 않는다`() {
        val closedAt = NOW.minusDays(3)
        insertClosedOpening(id = 1, closedAt, learnedUntil = closedAt)
        insertClosedOpening(id = 2, closedAt, learnedUntil = closedAt.plusSeconds(1))

        assertThat(store.findDue(limit = 10).map { it.bidResultId }).containsExactly(1)
    }

    @Test
    fun `다시 입찰한 개찰은 첫 마감이 아니라 재입찰 마감까지 배운 예측을 넣어 본다`() {
        val rebidClosedAt = NOW.minusHours(1)
        insertClosedOpening(id = 1, closedAt = NOW.minusDays(3), learnedUntil = rebidClosedAt)
        insertRebid(id = 2)
        // 분류가 다른 입찰의 재입찰 마감은 이 개찰의 마감이 아니다.
        jdbc.update(
            """
            INSERT INTO bid_notice_results (id, bid_notice_id, bid_clsfc_no, rbid_no, result_status, rebid_deadline_at)
            VALUES (1, 1001, '1', '000', 'REBID', ?), (2, 1001, '1', '001', 'OPENED', NULL), (3, 1001, '2', '000', 'REBID', ?)
            """,
            rebidClosedAt,
            NOW,
        )

        assertThat(store.findDue(limit = 10).map { it.bidResultId }).containsExactly(2)

        jdbc.update("UPDATE bid_notice_rate_forecasts SET learned_until = ? WHERE bid_notice_id = 1001", rebidClosedAt.plusSeconds(1))
        assertThat(store.findDue(limit = 10)).isEmpty()
    }

    @Test
    fun `다시 넣어 본 결과는 전의 순위를 남기지 않고 바꾼다`() {
        fixture.insertOpening(id = 1, openedAt = NOW, bids = BIDS)

        store.save(BidForecastOutcomeSaveCommand(1, ELIGIBLE, NOW))
        val first = requireNotNull(standings.findForecastOutcome(1_001, 1))
        assertThat(first.bidAmount).isEqualByComparingTo("90832500")
        assertThat(first.companyCount).isEqualTo(3)
        assertThat(first.standing)
            .isEqualTo(BidStandingReadModel(BigDecimal("100.9250"), BidAmountPosition.ELIGIBLE, 2, null, 17, 1))
        store.save(BidForecastOutcomeSaveCommand(1, BELOW_MINIMUM, NOW))

        val second = requireNotNull(standings.findForecastOutcome(1_001, 1))
        assertThat(second.standing.position).isEqualTo(BidAmountPosition.BELOW_MINIMUM)
        assertThat(second.standing.openingRank).isNull()
        assertThat(second.standing.belowMinimumOrder).isEqualTo(3)
        assertThat(standings.findForecastOutcome(1_002, 1)).isNull()
        assertThat(standings.findForecastOutcome(1_001, 2)).isNull()
    }

    @Test
    fun `계산을 비운 개찰은 전에 넣어 본 결과가 남아 있어도 보여 주지 않는다`() {
        fixture.insertOpening(id = 1, openedAt = NOW, bids = BIDS, isCalculated = false)
        store.save(BidForecastOutcomeSaveCommand(1, ELIGIBLE, NOW))

        assertThat(standings.findForecastOutcome(1_001, 1)).isNull()
        assertThat(standings.findLatest(listOf(1_001), BIDDER)).isEmpty()
    }

    @Test
    fun `넣어 보는 사이에 개찰을 다시 계산했으면 그 결과를 보여 주지 않고 다시 고른다`() {
        insertOpening(id = 1, daysAgo = 1)
        val beforeRecalculation = store.findDue(limit = 10).single()
        recalculate(analyzedAt = NOW, reservePriceRange = 3)
        store.save(BidForecastOutcomeSaveCommand(1, ELIGIBLE, beforeRecalculation.analyzedAt))

        assertThat(standings.findForecastOutcome(1_001, 1)).isNull()
        assertThat(standings.findLatest(listOf(1_001), BIDDER).getValue(1_001).forecast).isNull()

        val afterRecalculation = store.findDue(limit = 10).single()
        store.save(BidForecastOutcomeSaveCommand(1, ELIGIBLE, afterRecalculation.analyzedAt))
        assertThat(standings.findForecastOutcome(1_001, 1)).isNotNull()
        assertThat(standings.findLatest(listOf(1_001), BIDDER).getValue(1_001).forecast).isNotNull()
        assertThat(store.findDue(limit = 10)).isEmpty()
    }

    @Test
    fun `넣어 보는 사이에 예비가격 범위가 바뀌었으면 결과를 보여 주지도 다시 고르지도 않는다`() {
        insertOpening(id = 1, daysAgo = 1)
        val beforeRecalculation = store.findDue(limit = 10).single()
        recalculate(analyzedAt = NOW, reservePriceRange = 2)
        store.save(BidForecastOutcomeSaveCommand(1, ELIGIBLE, beforeRecalculation.analyzedAt))

        assertThat(standings.findForecastOutcome(1_001, 1)).isNull()
        assertThat(store.findDue(limit = 10)).isEmpty()
    }

    @Test
    fun `공고마다 가장 최근 개찰에서 AI 투찰가와 업체가 놓인 자리를 찾는다`() {
        fixture.insertOpening(id = 1, openedAt = NOW.minusDays(1), bids = BIDS, belowMinimumCount = 1)
        insertRebid(id = 2, bids = BIDS.reversed(), belowMinimumCount = 1)
        fixture.insertOpening(id = 3, openedAt = NOW, bids = listOf(Bid(bidderId = null)))
        fixture.insertOpening(id = 4, openedAt = NOW, bids = BIDS, isCalculated = false)
        store.save(BidForecastOutcomeSaveCommand(1, ELIGIBLE, NOW.minusDays(1)))
        store.save(BidForecastOutcomeSaveCommand(3, ELIGIBLE, NOW))

        val latest = standings.findLatest(listOf(1_001, 1_003, 1_004, 1_005), BIDDER)

        assertThat(latest).containsOnlyKeys(1_001, 1_003)
        assertThat(latest.getValue(1_001).forecast).isNull()
        assertThat(latest.getValue(1_001).bidder)
            .isEqualTo(BidStandingReadModel(BigDecimal("100.5000"), BidAmountPosition.ELIGIBLE, 1, null, 12, 1))
        assertThat(latest.getValue(1_003).forecast?.companyCount).isEqualTo(1)
        assertThat(latest.getValue(1_003).bidder).isNull()
        // 사업자번호를 모르는 업체를 소속 회사로 잘못 찾지 않는다.
        assertThat(standings.findLatest(listOf(1_003), bidderId = null).getValue(1_003).bidder).isNull()
    }

    @Test
    fun `나중에 열린 개찰이 있어도 업체가 참여한 개찰을 먼저 찾는다`() {
        fixture.insertOpening(id = 1, openedAt = NOW.minusDays(1), bids = BIDS, belowMinimumCount = 1)
        insertRebid(id = 2, bids = listOf(Bid(bidderId = null)))
        store.save(BidForecastOutcomeSaveCommand(1, ELIGIBLE, NOW.minusDays(1)))
        store.save(BidForecastOutcomeSaveCommand(2, BELOW_MINIMUM, NOW))

        val joined = standings.findLatest(listOf(1_001), BIDDER).getValue(1_001)
        assertThat(joined.bidder?.openingRank).isEqualTo(1)
        assertThat(joined.forecast?.standing?.position).isEqualTo(BidAmountPosition.ELIGIBLE)
        val latest = standings.findLatest(listOf(1_001), bidderId = null).getValue(1_001)
        assertThat(latest.forecast?.standing?.position).isEqualTo(BidAmountPosition.BELOW_MINIMUM)
    }

    private fun queued(): List<Long> =
        jdbc.queryForList("SELECT bid_result_id FROM bid_forecast_scoring_queue ORDER BY bid_result_id", Long::class.java)

    /** 공고 1001을 [NOW]에 다시 입찰한 개찰이다. */
    private fun insertRebid(
        id: Long,
        bids: List<Bid> = BIDS,
        belowMinimumCount: Int = 0,
    ) {
        fixture.insertOpening(id, NOW, bids, belowMinimumCount)
        jdbc.update("UPDATE bid_opening_analyses SET bid_notice_id = 1001 WHERE bid_result_id = ?", id)
    }

    /** [closedAt]에 투찰을 마감하고 [NOW]에 열린 개찰이다. */
    private fun insertClosedOpening(
        id: Long,
        closedAt: OffsetDateTime,
        learnedUntil: OffsetDateTime,
    ) {
        fixture.insertOpening(id, NOW, BIDS)
        jdbc.update("UPDATE bid_notices SET bid_end_date = ? WHERE id = ?", closedAt, id + 1_000)
        fixture.insertForecast(id + 1_000, learnedUntil = learnedUntil)
    }

    private fun recalculate(
        analyzedAt: OffsetDateTime,
        reservePriceRange: Int,
    ) {
        jdbc.update(
            "UPDATE bid_opening_analyses SET analyzed_at = ?, reserve_price_range = ? WHERE bid_result_id = 1",
            analyzedAt,
            reservePriceRange,
        )
    }

    private fun insertOpening(
        id: Long,
        daysAgo: Long,
        forecastRange: Int = 3,
        similarOpeningCount: Int = 30,
        isCalculated: Boolean = true,
    ) {
        fixture.insertOpening(id, NOW.minusDays(daysAgo), BIDS, isCalculated = isCalculated)
        fixture.insertForecast(id + 1_000, forecastRange, similarOpeningCount)
    }

    private companion object {
        const val BIDDER = 7
        private val NOW = OffsetDateTime.parse("2026-12-25T00:00:00Z")
        private val BIDS =
            listOf(
                Bid(bidderId = null, rate = 995_000),
                Bid(bidderId = BIDDER, rate = 1_005_000, openingRank = 1, combinationCount = 12),
                Bid(bidderId = null, rate = 1_010_000, openingRank = 2),
            )
        private val ELIGIBLE =
            BidAmountOutcomeResult(
                bidAmount = BigDecimal("90832500"),
                bidRate = BigDecimal("100.9250"),
                position = BidAmountPosition.ELIGIBLE,
                expectedRank = 2,
                belowMinimumOrder = null,
                combinationCount = 17,
                sameAmountCompanyCount = 1,
                firstPlaceProbability = BigDecimal("0.012454"),
                averageMultiple = BigDecimal("0.05"),
            )
        private val BELOW_MINIMUM =
            ELIGIBLE.copy(position = BidAmountPosition.BELOW_MINIMUM, expectedRank = null, belowMinimumOrder = 3)
    }
}
