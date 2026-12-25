package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.bidanalysis.StoredBidOpeningFixture.Bid
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastNoticeReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bidanalysis.forecast.RateForecast
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidForecastPersistenceAdapterTest {
    @Autowired
    private lateinit var source: BidForecastSourcePort

    @Autowired
    private lateinit var store: BidForecastStorePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: StoredBidOpeningFixture

    @BeforeEach
    fun setUp() {
        fixture = StoredBidOpeningFixture(jdbc)
        fixture.insertAgency(1, "합성시")
    }

    @Test
    fun `계산해 둔 개찰을 열린 순서대로 공고의 조건과 함께 읽는다`() {
        insertOpening(id = 1, openedAt = NOW.minusDays(1))
        insertOpening(id = 3, openedAt = NOW.minusDays(2))
        insertOpening(id = 2, openedAt = NOW.minusDays(2))
        insertOpening(id = 4, openedAt = NOW.minusDays(3))
        insertOpening(id = 5, openedAt = NOW.minusDays(1), reservePriceRange = null)
        insertOpening(id = 6, openedAt = NOW.minusDays(1), isCalculated = false)
        insertOpening(id = 7, openedAt = NOW.minusDays(1), lowerLimitRate = "0")
        listOf("전문소방시설공사업" to null, "종합건설업" to "0002", "조경공사업" to "0001").forEachIndexed { index, (name, code) ->
            insertIndustry(noticeId = 1_002, name, code, order = index + 1)
        }
        insertRegion(noticeId = 1_002, regionId = null, order = 1)
        insertRegion(noticeId = 1_002, regionId = 12, order = 2)

        val openings = source.findOpenings(openedFrom = NOW.minusDays(2), after = null, limit = 2)

        assertThat(openings.map { it.bidResultId }).containsExactly(2, 3)
        val opening = openings.first()
        assertThat(opening.notice)
            .isEqualTo(ForecastNoticeReadModel(1_002, "적격심사제", 30, true, "0001,0002,전문소방시설공사업", "12,합성 지역 1"))
        assertThat(opening.openedAt).isEqualTo(NOW.minusDays(2))
        assertThat(opening.bidType).isEqualTo(BidType.CONSTRUCTION)
        assertThat(opening.reservePriceRange).isEqualTo(3)
        assertThat(opening.lowerLimitRate).isEqualByComparingTo("87.745")
        assertThat(opening.baseAmount).isEqualByComparingTo("100000000")
        assertThat(opening.aValue).isEqualByComparingTo("0")
        assertThat(opening.bidRates).containsExactly(99.5, 100.25)
        val rest = source.findOpenings(openedFrom = NOW.minusDays(2), after = openings.last(), limit = 2)
        assertThat(rest.map { it.bidResultId }).containsExactly(1)
        assertThat(rest.single().notice.industries).isNull()
        assertThat(rest.single().notice.regions).isNull()
    }

    @Test
    fun `투찰이 끝나기 전에 기초금액과 예비가격 범위가 공개됐는데 예측이 없는 공고만 채우게 한다`() {
        for (id in 1L..10L) insertOpening(id, openedAt = NOW.minusDays(1))
        jdbc.update("UPDATE bid_notices SET bid_end_date = ?, open_date = ?", CLOSED_AT, CLOSED_AT.plusHours(1))
        insertBaseAmount(noticeId = 1_001)
        insertBaseAmount(noticeId = 1_002)
        store.saveAll(listOf(forecastOf(noticeId = 1_002)))
        insertBaseAmount(noticeId = 1_003, publishedAt = CLOSED_AT)
        insertBaseAmount(noticeId = 1_004, publishedAt = null)
        insertBaseAmount(noticeId = 1_005, range = 2)
        insertBaseAmount(noticeId = 1_006)
        jdbc.update("UPDATE bid_notice_base_amounts SET deleted_at = now() WHERE bid_notice_id = 1006")
        // 투찰 마감일시가 없는 공고는 개찰일시까지 투찰한다.
        insertBaseAmount(noticeId = 1_007, publishedAt = CLOSED_AT.plusMinutes(59))
        jdbc.update("UPDATE bid_notices SET bid_end_date = NULL WHERE id = 1007")
        // 단가계약의 기초금액에는 원 아래도 있다. 개찰 결과의 금액과 원 아래까지 같아야 같은 금액이다.
        insertBaseAmount(noticeId = 1_009)
        jdbc.update("UPDATE bid_notice_base_amounts SET base_amount = 99999999.50 WHERE bid_notice_id = 1009")
        insertBaseAmount(noticeId = 1_010)
        jdbc.update("UPDATE bid_notice_base_amounts SET base_amount = 600.56 WHERE bid_notice_id = 1010")
        jdbc.update("UPDATE bid_opening_analyses SET base_amount = 600.56 WHERE bid_result_id = 10")

        val openings = source.findOpenings(openedFrom = NOW.minusDays(2), after = null, limit = 10)

        assertThat(openings).hasSize(10)
        assertThat(openings.filter { it.needsForecast }.map { it.bidResultId }).containsExactly(1, 7, 10)
    }

    @Test
    fun `입찰분류마다 기초금액이 다른 공고는 배우지 않고, 제때 공개되지 않은 분류가 하나라도 있으면 채우지 않는다`() {
        for (id in 1L..7L) insertOpening(id, openedAt = NOW.minusDays(1), bidType = "GOODS")
        jdbc.update("UPDATE bid_notices SET bid_end_date = ?", CLOSED_AT)
        for (noticeId in 1_001L..1_007L) insertBaseAmount(noticeId, classificationNo = "1")
        insertBaseAmount(noticeId = 1_001, classificationNo = "2")
        insertBaseAmount(noticeId = 1_002, classificationNo = "2", publishedAt = null)
        insertBaseAmount(noticeId = 1_003, classificationNo = "2", amount = 200_000_000)
        insertBaseAmount(noticeId = 1_004, classificationNo = "2", range = 2)
        // 0원은 다른 금액이 아니라 아직 정하지 않은 금액이다.
        insertBaseAmount(noticeId = 1_005, classificationNo = "2", amount = 0)
        // 기초금액이 없어 구매품목이나 개찰 결과로만 알려진 분류다.
        jdbc.update(
            """
            INSERT INTO bid_notice_purchase_items
                (bid_notice_id, bid_clsfc_no, product_sequence_no, last_source_payload_id, last_target_id)
            VALUES (1006, '2', 1, 1, 1)
            """,
        )
        jdbc.update(
            """
            INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status)
            VALUES (1007, '2', '000', 'OPENED')
            """,
        )

        val openings = source.findOpenings(openedFrom = NOW.minusDays(2), after = null, limit = 10)

        assertThat(openings.map { it.bidResultId }).containsExactly(1, 2, 4, 5, 6, 7)
        assertThat(openings.filter { it.needsForecast }.map { it.bidResultId }).containsExactly(1)
    }

    @Test
    fun `추첨한 예정가격에 따라 1순위를 가리는 규칙이 달라지는 개찰은 배우지 않는다`() {
        // 사정률 103%로 투찰한 금액이 가장 낮은 예정가격인 기초금액의 97.5%를 넘으면 예정가격을 넘는 추첨이 생긴다.
        insertOpening(id = 1, openedAt = NOW.minusDays(1), lowerLimitRate = "94.6")
        insertOpening(id = 2, openedAt = NOW.minusDays(1), lowerLimitRate = "94.7")
        insertOpening(id = 3, openedAt = NOW.minusDays(1), aValue = 50_000_000)
        insertOpening(id = 4, openedAt = NOW.minusDays(1), aValue = 60_000_000)
        // 순공사원가 규칙은 예정가격이 100억 원 미만인 공사에만 있고, 예정가격은 기초금액의 97%부터 103%까지다.
        insertOpening(id = 5, openedAt = NOW.minusDays(1), baseAmount = 9_699_000_000)
        insertOpening(id = 6, openedAt = NOW.minusDays(1), baseAmount = 9_700_000_000)
        insertOpening(id = 7, openedAt = NOW.minusDays(1), baseAmount = 10_310_000_000)
        insertOpening(id = 8, openedAt = NOW.minusDays(1), baseAmount = 10_311_000_000)
        insertOpening(id = 9, openedAt = NOW.minusDays(1), baseAmount = 10_000_000_000, bidType = "GOODS")
        // 순공사원가의 98%도 탈락선이다. 순공사원가가 기초금액의 97%면 103%일 때 97.9%가 되어 가장 낮은 예정가격을 넘는다.
        insertOpening(id = 10, openedAt = NOW.minusDays(1))
        insertBaseAmount(noticeId = 1_010, cost = 96_000_000)
        insertOpening(id = 11, openedAt = NOW.minusDays(1))
        insertBaseAmount(noticeId = 1_011, cost = 97_000_000)
        insertOpening(id = 12, openedAt = NOW.minusDays(1), baseAmount = 10_311_000_000)
        insertBaseAmount(noticeId = 1_012, amount = 10_311_000_000, cost = 10_311_000_000)
        // 기초금액을 아직 정하지 않은 0원 줄에도 순공사원가는 있을 수 있다.
        insertOpening(id = 13, openedAt = NOW.minusDays(1))
        insertBaseAmount(noticeId = 1_013, amount = 0, cost = 97_000_000)
        // 개찰 결과에만 있는 순공사원가는 예정가격에 맞춘 값이다. 기초금액에 맞춰 원 아래를 버리면 96,592,033원과 96,592,034원이고,
        // 103%와 98%를 곱할 때마다 원 단위로 올리면 97,499,999원과 97,500,001원이 되어 둘째만 97.5%를 넘는다.
        for (id in 14L..16L) insertOpening(id, openedAt = NOW.minusDays(1))
        jdbc.update(
            """
            INSERT INTO bid_notice_results
                (id, bid_notice_id, bid_clsfc_no, rbid_no, result_status, planned_price, planned_price_pure_construction_cost)
            VALUES (14, 1014, '1', '000', 'OPENED', 100000060.05, 96592092), (15, 1015, '1', '000', 'OPENED', 100000060, 96592092),
                   (16, 1016, '1', '000', 'OPENED', 100000060, 99000000)
            """,
        )
        // 기초금액과 함께 공개된 순공사원가가 있으면 개찰 결과의 값은 보지 않는다.
        insertBaseAmount(noticeId = 1_016, cost = 90_000_000)
        // 낙찰하한가는 0.01원 단위로 올린다. 975.972998원이 975.98원이 되어 가장 낮은 예정가격 975.975원을 넘는다.
        insertOpening(id = 17, openedAt = NOW.minusDays(1), lowerLimitRate = "94.66", baseAmount = 1_001)

        val openings = source.findOpenings(openedFrom = NOW.minusDays(2), after = null, limit = 20)

        assertThat(openings.map { it.bidResultId }).containsExactly(1, 3, 5, 8, 9, 10, 12, 14, 16)
    }

    @Test
    fun `예측을 공고마다 한 번만 저장하고 이미 있으면 그대로 둔다`() {
        insertNotice(id = 1)
        store.saveAll(emptyList())
        store.saveAll(listOf(forecastOf(noticeId = 1)))
        store.saveAll(listOf(forecastOf(noticeId = 1, rate = 101.025)))

        val row = jdbc.queryForMap("SELECT * FROM bid_notice_rate_forecasts")
        assertThat(row["is_backtest"]).isEqualTo(true)
        assertThat(row["reserve_price_range"].toString()).isEqualTo("3")
        assertThat(row["recommended_rate"]).isEqualTo(1_005_250)
        assertThat(row["first_place_probability"]).isEqualTo(0.03)
        assertThat(row["average_probability"]).isEqualTo(0.02)
        assertThat(row["expected_company_count"]).isEqualTo(50)
        assertThat(row["expected_company_count_low"]).isEqualTo(30)
        assertThat(row["expected_company_count_high"]).isEqualTo(90)
        assertThat(row["similar_opening_count"]).isEqualTo(700)
        assertThat(jdbc.queryForObject("SELECT first_place_chances[2] FROM bid_notice_rate_forecasts", Double::class.java)).isEqualTo(0.5)
        assertThat(jdbc.queryForObject("SELECT company_shares[60] FROM bid_notice_rate_forecasts", Double::class.java)).isEqualTo(59.0)
    }

    private fun insertOpening(
        id: Long,
        openedAt: OffsetDateTime,
        reservePriceRange: Int? = 3,
        isCalculated: Boolean = true,
        lowerLimitRate: String = "87.745",
        bidType: String = "CONSTRUCTION",
        baseAmount: Long = 100_000_000,
        aValue: Long = 0,
    ) {
        val bids = listOf(Bid(bidderId = null, rate = 995_000), Bid(bidderId = null, rate = 1_002_500))
        fixture.insertOpening(id, openedAt, bids, reservePriceRange = reservePriceRange, bidType = bidType, isCalculated = isCalculated)
        if (isCalculated) {
            jdbc.update("UPDATE bid_opening_analyses SET base_amount = ?, a_value = ? WHERE bid_result_id = ?", baseAmount, aValue, id)
        }
        jdbc.update(
            """
            UPDATE bid_notices
            SET lower_bound_rate = ?::numeric, successful_bid_method = '적격심사제', ordering_region_id = 30, is_local_restricted = true
            WHERE id = ?
            """,
            lowerLimitRate,
            id + 1_000,
        )
    }

    private fun insertBaseAmount(
        noticeId: Long,
        classificationNo: String? = null,
        amount: Long = 100_000_000,
        publishedAt: OffsetDateTime? = CLOSED_AT.minusSeconds(1),
        range: Int = 3,
        cost: Long? = null,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_base_amounts
                (bid_notice_id, scope, bid_classification_no, base_amount, base_amount_opened_at, reserve_price_range_begin_rate,
                 reserve_price_range_end_rate, pure_construction_cost, source_input_at, source_payload_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, now(), 1)
            """,
            noticeId,
            if (classificationNo == null) "NOTICE" else "CLASSIFICATION",
            classificationNo,
            amount,
            publishedAt,
            -range,
            range,
            cost,
        )
    }

    private fun insertNotice(id: Long) {
        jdbc.update(
            """
            INSERT INTO bid_notices (id, bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
            VALUES (?, 'FORECAST-' || ?, '000', '예측할 공고', 'CONSTRUCTION', 'NORMAL')
            """,
            id,
            id,
        )
    }

    private fun insertIndustry(
        noticeId: Long,
        name: String,
        code: String?,
        order: Int,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_license_limit_current_industries
                (bid_notice_id, industry_key, industry_code, industry_name, mapped_to_master, reference_status, from_notice_api,
                 from_industry_master, display_order)
            VALUES (?, ?, ?, ?, false, 'UNMAPPED', true, false, ?)
            """,
            noticeId,
            name,
            code,
            name,
            order,
        )
    }

    private fun insertRegion(
        noticeId: Long,
        regionId: Long?,
        order: Int,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_participation_region_current_items
                (bid_notice_id, region_id, source_payload_id, raw_region_name, mapping_status, display_order)
            VALUES (?, ?, 1, ?, 'UNMATCHED', ?)
            """,
            noticeId,
            regionId,
            "합성 지역 $order",
            order,
        )
    }

    private fun forecastOf(
        noticeId: Long,
        rate: Double = 100.525,
    ) = BidForecastSaveCommand(
        bidNoticeId = noticeId,
        reservePriceRange = 3,
        forecast =
            RateForecast(
                recommendedRate = rate,
                firstPlaceProbability = 0.03,
                averageProbability = 0.02,
                companyCount = 50,
                companyCountLow = 30,
                companyCountHigh = 90,
                similarOpeningCount = 700,
                firstPlaceChances = DoubleArray(120) { it / 2.0 },
                companyShares = DoubleArray(60) { it.toDouble() },
                learnedFrom = NOW.minusDays(60).toInstant(),
                learnedUntil = NOW.minusDays(1).toInstant(),
            ),
        generatedAt = NOW,
    )

    private companion object {
        private val NOW = OffsetDateTime.parse("2026-12-25T00:00:00Z")
        private val CLOSED_AT = NOW.minusDays(1).minusHours(2)
    }
}
