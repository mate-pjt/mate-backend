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
        for (id in 1L..8L) insertOpening(id, openedAt = NOW.minusDays(1))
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

        val openings = source.findOpenings(openedFrom = NOW.minusDays(2), after = null, limit = 10)

        assertThat(openings).hasSize(8)
        assertThat(openings.filter { it.needsForecast }.map { it.bidResultId }).containsExactly(1, 7)
    }

    @Test
    fun `입찰분류마다 기초금액이 다른 공고는 배우지 않고 하나라도 늦게 공개됐거나 범위가 다르면 채우지 않는다`() {
        for (id in 1L..4L) insertOpening(id, openedAt = NOW.minusDays(1))
        jdbc.update("UPDATE bid_notices SET bid_end_date = ?", CLOSED_AT)
        for (noticeId in 1_001L..1_004L) insertBaseAmount(noticeId, classificationNo = "1")
        insertBaseAmount(noticeId = 1_001, classificationNo = "2")
        insertBaseAmount(noticeId = 1_002, classificationNo = "2", publishedAt = null)
        insertBaseAmount(noticeId = 1_003, classificationNo = "2", amount = 200_000_000)
        insertBaseAmount(noticeId = 1_004, classificationNo = "2", range = 2)

        val openings = source.findOpenings(openedFrom = NOW.minusDays(2), after = null, limit = 10)

        assertThat(openings.map { it.bidResultId }).containsExactly(1, 2, 4)
        assertThat(openings.filter { it.needsForecast }.map { it.bidResultId }).containsExactly(1)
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
    ) {
        val bids = listOf(Bid(bidderId = null, rate = 995_000), Bid(bidderId = null, rate = 1_002_500))
        fixture.insertOpening(id, openedAt, bids, reservePriceRange = reservePriceRange, isCalculated = isCalculated)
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
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_base_amounts
                (bid_notice_id, scope, bid_classification_no, base_amount, base_amount_opened_at, reserve_price_range_begin_rate,
                 reserve_price_range_end_rate, source_input_at, source_payload_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, now(), 1)
            """,
            noticeId,
            if (classificationNo == null) "NOTICE" else "CLASSIFICATION",
            classificationNo,
            amount,
            publishedAt,
            -range,
            range,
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
