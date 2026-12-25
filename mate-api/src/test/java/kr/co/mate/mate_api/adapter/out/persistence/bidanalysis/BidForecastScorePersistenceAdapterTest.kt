package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.bidanalysis.StoredBidOpeningFixture.Bid
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountOutcomeResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastOutcomeStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastScoreReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastOutcomeSaveCommand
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
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidForecastScorePersistenceAdapterTest {
    @Autowired
    private lateinit var scores: BidForecastScoreReadPort

    @Autowired
    private lateinit var outcomes: BidForecastOutcomeStorePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: StoredBidOpeningFixture

    @BeforeEach
    fun setUp() {
        fixture = StoredBidOpeningFixture(jdbc)
        fixture.insertAgency(1, "합성시")
    }

    @Test
    fun `업무와 달과 주와 확률 구간이 같은 개찰끼리 더한다`() {
        // 한국 시각으로 12월 1일 화요일 0시다.
        insertScored(id = 1, openedAt = "2026-11-30T15:00:00Z", outcome(combinationCount = 273, openingRank = 1), isBacktest = true)
        insertScored(id = 2, openedAt = "2026-12-04T02:00:00Z", outcome(openingRank = 10), companyCount = 91)
        insertScored(id = 3, openedAt = "2026-12-04T03:00:00Z", outcome(openingRank = 11), abovePlannedPriceCount = 1)
        // 같은 주지만 11월인 개찰 둘이다. 월요일 0시와 12월이 되기 직전에 열렸다.
        insertScored(id = 10, openedAt = "2026-11-29T15:00:00Z", outcome(openingRank = 1))
        insertScored(id = 11, openedAt = "2026-11-30T14:59:00Z", outcome(openingRank = 1))
        insertScored(id = 4, openedAt = "2026-11-29T14:59:00Z", outcome(openingRank = null))
        insertScored(id = 5, openedAt = "2026-12-04T03:00:00Z", outcome(openingRank = 1), probability = 0.0301)
        insertScored(id = 6, openedAt = "2026-12-04T03:00:00Z", outcome(openingRank = 1), bidType = "GOODS")
        insertScored(id = 7, openedAt = "2026-08-31T03:00:00Z", outcome(openingRank = 1))
        insertScored(id = 8, openedAt = "2026-12-04T03:00:00Z", outcome(openingRank = 1), isCalculated = false)
        insertScored(id = 9, openedAt = "2026-12-04T03:00:00Z", outcome(openingRank = 1), analyzedAt = "2026-12-04T02:59:59Z")

        val groups = scores.summarize(OPENED_FROM, EDGES).associateBy { listOf(it.bidType, it.month, it.weekStart, it.probabilityBand) }

        val (november, december) = YearMonth.of(2026, 11) to YearMonth.of(2026, 12)
        val (lastWeek, week) = LocalDate.parse("2026-11-23") to LocalDate.parse("2026-11-30")
        assertThat(groups.mapValues { it.value.openingCount }).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                listOf(BidType.CONSTRUCTION, december, week, 1) to 3,
                listOf(BidType.CONSTRUCTION, november, week, 1) to 2,
                listOf(BidType.CONSTRUCTION, november, lastWeek, 1) to 1,
                listOf(BidType.CONSTRUCTION, december, week, 2) to 1,
                listOf(BidType.GOODS, december, week, 1) to 1,
            ),
        )
        val group = groups.getValue(listOf(BidType.CONSTRUCTION, december, week, 1))
        assertThat(group.period.firstOpenedAt.toInstant()).isEqualTo(OffsetDateTime.parse("2026-11-30T15:00:00Z").toInstant())
        assertThat(group.period.lastOpenedAt.toInstant()).isEqualTo(OffsetDateTime.parse("2026-12-04T03:00:00Z").toInstant())
        assertThat(listOf(group.backtestCount, group.firstPlaceCount, group.topTenCount)).containsExactly(1, 1, 2)
        // 참여 업체는 40곳, 91곳, 40곳이고 예상한 범위는 30~90곳이다.
        assertThat(group.companyCountInRange).isEqualTo(2)
        assertThat(group.expectation.expectedCount).isCloseTo(0.2, within(1e-9))
        assertThat(group.expectation.averageCount).isCloseTo(2 / 41.0 + 1 / 92.0, within(1e-9))
        assertThat(group.predictedCount).isCloseTo(0.06, within(1e-9))
        val missed = groups.getValue(listOf(BidType.CONSTRUCTION, november, lastWeek, 1))
        assertThat(missed.belowMinimumCount).isEqualTo(1)
    }

    @Test
    fun `같은 금액을 낸 업체가 있으면 누가 1순위일지 추첨으로 정하므로 1순위로 세지 않는다`() {
        val openedAt = "2026-12-01T02:00:00Z"
        insertScored(id = 1, openedAt, outcome(openingRank = 1, combinationCount = 273))
        insertScored(id = 2, openedAt, outcome(openingRank = 1, combinationCount = 273).copy(sameAmountCompanyCount = 2))

        val group = scores.summarize(OPENED_FROM, EDGES).single()

        assertThat(listOf(group.openingCount, group.firstPlaceCount, group.topTenCount)).containsExactly(2, 1, 2)
        assertThat(group.expectation.expectedCount).isCloseTo(0.3, within(1e-9))
    }

    @Test
    fun `실제 1순위 업체의 기대값은 1순위가 있던 개찰에서만 더한다`() {
        insertScored(id = 1, openedAt = "2026-12-01T02:00:00Z", outcome(openingRank = 2))
        insertScored(id = 2, openedAt = "2026-12-01T02:00:00Z", outcome(openingRank = 2), abovePlannedPriceCount = 39)

        val group = scores.summarize(OPENED_FROM, EDGES).single()

        // 하한선 미달 한 곳 다음의 업체가 546가지를 두 곳이 나눠 갖는다.
        assertThat(group.actualExpectation.expectedCount).isCloseTo(0.2, within(1e-9))
        assertThat(group.actualExpectation.averageCount).isCloseTo(1 / 40.0, within(1e-9))
    }

    @Test
    fun `실제 1순위 업체보다 1순위 확률이 높았던 개찰을 센다`() {
        val openedAt = "2026-12-01T02:00:00Z"
        // 실제 1순위 금액은 두 곳이 546가지를 나눠 가져 한 곳에 273가지다.
        insertScored(id = 1, openedAt, outcome(combinationCount = 274))
        insertScored(id = 2, openedAt, outcome(combinationCount = 273))
        insertScored(id = 3, openedAt, outcome(combinationCount = 548).copy(sameAmountCompanyCount = 2))
        insertScored(id = 4, openedAt, outcome(combinationCount = 500).copy(sameAmountCompanyCount = 2))
        insertScored(id = 5, openedAt, outcome(combinationCount = 1_365), abovePlannedPriceCount = 39)

        val group = scores.summarize(OPENED_FROM, EDGES).single()

        assertThat(listOf(group.openingCount, group.actualFirstPlaceCount, group.betterThanActualCount)).containsExactly(5, 4, 2)
    }

    @Test
    fun `참여 업체 수 예측은 많게 본 것과 적게 본 것을 같은 배율로 센다`() {
        assertThat(scores.findCompanyCountErrorRatio(OPENED_FROM)).isNull()
        insertScored(id = 1, openedAt = "2026-12-01T02:00:00Z", outcome(), companyCount = 2, expectedCompanyCount = 5)
        insertScored(id = 2, openedAt = "2026-12-01T02:00:00Z", outcome(), companyCount = 150, expectedCompanyCount = 50)
        insertScored(id = 3, openedAt = "2026-12-01T02:00:00Z", outcome(), companyCount = 50, expectedCompanyCount = 50)

        // 2.5배 적었고, 3배 많았고, 꼭 맞았다.
        assertThat(requireNotNull(scores.findCompanyCountErrorRatio(OPENED_FROM))).isCloseTo(2.5, within(1e-9))
    }

    @Test
    fun `최근 개찰부터 AI 투찰가와 실제 예정가격을 읽는다`() {
        insertScored(id = 1, openedAt = "2026-12-01T02:00:00Z", outcome(openingRank = 5))
        insertScored(id = 2, openedAt = "2026-12-03T02:00:00Z", outcome(openingRank = null))
        insertScored(id = 3, openedAt = "2026-12-02T02:00:00Z", outcome())
        insertScored(id = 4, openedAt = "2026-08-31T02:00:00Z", outcome())
        insertScored(id = 5, openedAt = "2026-12-04T02:00:00Z", outcome(), analyzedAt = "2026-12-04T01:59:59Z")

        val recent = scores.findRecent(OPENED_FROM, limit = 2)

        assertThat(recent.map { it.bidNoticeId }).containsExactly(1_002, 1_003)
        val latest = recent.first()
        assertThat(latest.noticeName).isEqualTo("공고 1002")
        assertThat(latest.plannedPriceRate).isEqualTo(BigDecimal("100.2818"))
        assertThat(latest.outcome.companyCount).isEqualTo(40)
        assertThat(latest.outcome.standing.position).isEqualTo(BidAmountPosition.BELOW_MINIMUM)
        assertThat(scores.findRecent(OPENED_FROM, limit = 10)).hasSize(3)
    }

    @Test
    fun `재입찰 때 새로 배운 예측은 앞 개찰의 성적에 섞지 않는다`() {
        val openedAt = "2026-12-01T02:00:00Z"
        insertScored(id = 1, openedAt, outcome(openingRank = 1), expectedCompanyCount = 40)
        insertScored(id = 2, openedAt, outcome(openingRank = 1), expectedCompanyCount = 80, learnedUntil = "2026-12-01T02:00:01Z")

        assertThat(scores.summarize(OPENED_FROM, EDGES).single().openingCount).isEqualTo(1)
        assertThat(scores.findCompanyCountErrorRatio(OPENED_FROM)).isEqualTo(1.0)
        assertThat(scores.findRecent(OPENED_FROM, limit = 10).map { it.bidNoticeId }).containsExactly(1_001)
    }

    /** 첫 업체는 하한선 미달이고, 다음 두 업체가 같은 금액으로 1순위를 나눠 갖는 개찰이다. */
    private fun insertScored(
        id: Long,
        openedAt: String,
        outcome: BidAmountOutcomeResult,
        companyCount: Int = 40,
        abovePlannedPriceCount: Int = 0,
        probability: Double = 0.02,
        expectedCompanyCount: Int = 50,
        isBacktest: Boolean = false,
        bidType: String = "CONSTRUCTION",
        isCalculated: Boolean = true,
        analyzedAt: String = openedAt,
        learnedUntil: String = openedAt,
    ) {
        val bids = List(companyCount) { Bid(bidderId = null, combinationCount = if (it in 1..2) 546 else 0, sameAmountCount = 2) }
        fixture.insertOpening(
            id = id,
            openedAt = OffsetDateTime.parse(openedAt),
            bids = bids,
            belowMinimumCount = 1,
            abovePlannedPriceCount = abovePlannedPriceCount,
            bidType = bidType,
            isCalculated = isCalculated,
        )
        fixture.insertForecast(
            noticeId = id + 1_000,
            isBacktest = isBacktest,
            firstPlaceProbability = probability,
            expectedCompanyCounts = Triple(30, expectedCompanyCount, 90),
            learnedUntil = OffsetDateTime.parse(learnedUntil),
        )
        outcomes.save(BidForecastOutcomeSaveCommand(id, outcome, OffsetDateTime.parse(analyzedAt)))
    }

    private fun outcome(
        openingRank: Int? = 3,
        combinationCount: Int = 0,
    ) = BidAmountOutcomeResult(
        bidAmount = BigDecimal("90832500"),
        bidRate = BigDecimal("100.9250"),
        position = if (openingRank == null) BidAmountPosition.BELOW_MINIMUM else BidAmountPosition.ELIGIBLE,
        expectedRank = openingRank,
        belowMinimumOrder = if (openingRank == null) 1 else null,
        combinationCount = combinationCount,
        sameAmountCompanyCount = 1,
        firstPlaceProbability = BigDecimal.ZERO,
        averageMultiple = BigDecimal.ZERO,
    )

    private companion object {
        private val OPENED_FROM = OffsetDateTime.parse("2026-09-01T00:00:00Z")
        private val EDGES = listOf(BigDecimal("0.01"), BigDecimal("0.03"), BigDecimal("0.06"))
    }
}
