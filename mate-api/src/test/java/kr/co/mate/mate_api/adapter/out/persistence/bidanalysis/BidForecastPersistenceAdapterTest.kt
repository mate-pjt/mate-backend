package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.bidanalysis.StoredBidOpeningFixture.Bid
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListSort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastNoticePageReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastNoticeReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastNoticeReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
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
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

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
    private lateinit var forecasts: BidForecastReadPort

    @Autowired
    private lateinit var forecastNotices: BidForecastNoticeReadPort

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
        store.saveAll(listOf(forecastOf(noticeId = 1_002, isBacktest = true)))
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
    fun `공사의 순공사원가는 기초금액과 함께 공개된 값을 읽고 없으면 개찰 결과의 값을 기초금액에 맞춘다`() {
        for (id in 1L..4L) insertOpening(id, openedAt = NOW.minusDays(1))
        insertOpening(id = 5, openedAt = NOW.minusDays(1), bidType = "GOODS")
        insertBaseAmount(noticeId = 1_001, cost = 90_000_000)
        // 기초금액을 아직 정하지 않은 0원 줄에도 순공사원가는 있을 수 있다.
        insertBaseAmount(noticeId = 1_002, amount = 0, cost = 80_000_000)
        insertBaseAmount(noticeId = 1_005, cost = 90_000_000)
        // 개찰 결과의 순공사원가는 예정가격에 맞춘 값이다: 96,592,093 × 1억 ÷ 100,000,060의 원 아래를 버린다.
        jdbc.update(
            """
            INSERT INTO bid_notice_results
                (id, bid_notice_id, bid_clsfc_no, rbid_no, result_status, planned_price, planned_price_pure_construction_cost)
            VALUES (1, 1001, '1', '000', 'OPENED', 100000060, 96592093), (3, 1003, '1', '000', 'OPENED', 100000060, 96592093)
            """,
        )

        val openings = source.findOpenings(openedFrom = NOW.minusDays(2), after = null, limit = 10)

        assertThat(openings.map { it.pureConstructionCost?.toLong() }).containsExactly(90_000_000, 80_000_000, 96_592_035, null, null)
    }

    @Test
    fun `지금 투찰할 수 있고 예측이 없거나 오래된 공고만 찾는다`() {
        insertNotice(id = 1)
        insertNotice(id = 2, bidEndDate = null, openDate = NOW.plusSeconds(1))
        insertNotice(id = 3, bidEndDate = NOW, openDate = NOW.plusDays(1))
        insertNotice(id = 4, bidEndDate = null, openDate = NOW)
        insertNotice(id = 5, isPublished = false)
        insertNotice(id = 6, status = "CANCELLED")
        insertNotice(id = 7, priceMethod = "단일예가")
        insertNotice(id = 8, lowerLimitRate = "0")
        insertNotice(id = 9, baseAmount = 0)
        insertNotice(id = 10)
        // 마감이 남았어도 결과가 먼저 발표될 수 있다.
        insertNotice(id = 11)
        announceResult(noticeId = 11)
        insertNotice(id = 12)
        insertNextRound(id = 13, of = 12)
        insertNotice(id = 14)
        insertNextRound(id = 15, of = 14, status = "CANCELLED")

        assertThat(findDue()).containsExactly(1, 2, 10, 13)

        store.saveAll(listOf(forecastOf(noticeId = 1, generatedAt = NOW), forecastOf(noticeId = 10, generatedAt = NOW.minusSeconds(1))))
        assertThat(findDue()).containsExactly(2, 10, 13)
    }

    @Test
    fun `예측한 뒤에 예비가격 범위가 바뀐 공고는 오래되지 않았어도 다시 찾는다`() {
        insertNotice(id = 1)
        insertNotice(id = 2)
        store.saveAll(listOf(forecastOf(noticeId = 1), forecastOf(noticeId = 2)))
        assertThat(findDue()).isEmpty()

        jdbc.update(
            """
            UPDATE bid_notice_base_amounts SET reserve_price_range_begin_rate = -2, reserve_price_range_end_rate = 2
            WHERE bid_notice_id = 1
            """,
        )
        assertThat(findDue()).containsExactly(1)

        store.saveAll(listOf(forecastOf(noticeId = 1, reservePriceRange = 2)))
        assertThat(findDue()).isEmpty()
    }

    @Test
    fun `투찰이 끝나기 전의 예측은 새것으로 바꾸고 끝난 뒤에 채우는 예측은 있는 것을 지킨다`() {
        insertNotice(id = 1)
        assertThat(store.saveAll(emptyList())).isZero()
        assertThat(store.saveAll(listOf(forecastOf(noticeId = 1, rate = 100.525, isBacktest = true)))).isEqualTo(1)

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

        store.saveAll(listOf(forecastOf(noticeId = 1, rate = 101.025)))
        assertThat(savedRate()).isEqualTo(1_010_250)
        assertThat(store.saveAll(listOf(forecastOf(noticeId = 1, rate = 99.025, isBacktest = true)))).isZero()
        assertThat(savedRate()).isEqualTo(1_010_250)
        store.saveAll(listOf(forecastOf(noticeId = 1, rate = 99.525)))
        assertThat(savedRate()).isEqualTo(995_250)
    }

    @Test
    fun `저장하는 순간에 투찰할 수 없는 공고에는 새로 넣지도, 있던 예측을 고치지도 않는다`() {
        for (id in 1L..6L) insertNotice(id)
        store.saveAll((1L..5L).map { forecastOf(noticeId = it, rate = 100.525) })
        jdbc.update("UPDATE bid_notices SET bid_end_date = ? WHERE id IN (2, 6)", NOW)
        announceResult(noticeId = 3)
        jdbc.update("UPDATE bid_notices SET status = 'CANCELLED' WHERE id = 4")
        insertNextRound(id = 7, of = 5)

        // 2번과 6번은 예측을 마친 뒤, 저장하기 전에 마감됐다.
        val savedCount = store.saveAll((1L..6L).map { forecastOf(noticeId = it, rate = 99.525, generatedAt = NOW.minusSeconds(1)) })

        assertThat(savedCount).isEqualTo(1)
        val rates = jdbc.queryForList("SELECT recommended_rate FROM bid_notice_rate_forecasts ORDER BY bid_notice_id", Int::class.java)
        assertThat(rates).containsExactly(995_250, 1_005_250, 1_005_250, 1_005_250, 1_005_250)
        // 끝난 개찰에 채우는 예측은 투찰이 끝난 공고에 저장한다.
        assertThat(store.saveAll(listOf(forecastOf(noticeId = 6, isBacktest = true)))).isEqualTo(1)
    }

    @Test
    fun `투찰이 끝나기 전에 만든 예측을 공고 여러 개씩 그대로 되읽는다`() {
        for (id in 1L..6L) insertNotice(id)
        val saved = forecastOf(noticeId = 1)
        store.saveAll(listOf(saved, forecastOf(noticeId = 2, rate = 99.525), forecastOf(noticeId = 4, isBacktest = true)))
        store.saveAll(listOf(forecastOf(noticeId = 5), forecastOf(noticeId = 6)))
        // 투찰이 끝난 뒤에는 그대로 읽지만, 취소되거나 새 차수로 바뀐 공고의 예측은 읽지 않는다.
        jdbc.update("UPDATE bid_notices SET bid_end_date = ? WHERE id = 1", NOW)
        jdbc.update("UPDATE bid_notices SET status = 'CANCELLED' WHERE id = 5")
        insertNextRound(id = 7, of = 6)

        val read = forecasts.findAll(listOf(1, 3, 4, 5, 6))

        assertThat(read).containsOnlyKeys(1)
        val stored = read.getValue(1)
        assertThat(stored.reservePriceRange).isEqualTo(3)
        assertThat(stored.generatedAt).isEqualTo(NOW)
        assertThat(stored.forecast).usingRecursiveComparison().isEqualTo(saved.forecast)
    }

    @Test
    fun `아직 마감하지 않았고 믿을 만한 예측이 있는 공고를 마감이 빠른 순서로 읽는다`() {
        insertNotice(id = 1, bidEndDate = NOW.plusDays(2))
        insertNotice(id = 2, bidEndDate = null, openDate = NOW.plusDays(1))
        insertNotice(id = 3)
        insertNotice(id = 4)
        insertNotice(id = 5)
        for (id in 6L..11L) insertNotice(id)
        store.saveAll((listOf(1L, 2L) + (6L..11L)).map { forecastOf(it) })
        store.saveAll(listOf(forecastOf(noticeId = 4, isBacktest = true), forecastOf(noticeId = 5, similarOpeningCount = 29)))
        jdbc.update("UPDATE bid_notices SET bid_end_date = ? WHERE id = 6", NOW)
        jdbc.update("UPDATE bid_notices SET status = 'CANCELLED' WHERE id = 7")
        jdbc.update("DELETE FROM bid_notice_user_publications WHERE bid_notice_id = 8")
        insertNextRound(id = 12, of = 9)
        announceResult(noticeId = 10)
        jdbc.update("UPDATE bid_notices SET bid_end_date = NULL, open_date = NULL WHERE id = 11")
        jdbc.update("UPDATE bid_notices SET order_agency_name = '합성청', demand_agency_name = '' WHERE id = 1")
        jdbc.update("UPDATE bid_notices SET order_agency_name = '합성청', demand_agency_name = '합성시' WHERE id = 2")

        val page = findForecastNotices()

        assertThat(page.totalElements).isEqualTo(2)
        // 저장소는 같은 시각을 서버의 시간대로 돌려준다.
        assertThat(page.notices.map { it.copy(closesAt = it.closesAt.withOffsetSameInstant(NOW.offset)) }).containsExactly(
            BidForecastNoticePageReadModel.Notice(2, "예측할 공고", BidType.CONSTRUCTION, "합성시", NOW.plusDays(1)),
            BidForecastNoticePageReadModel.Notice(1, "예측할 공고", BidType.CONSTRUCTION, "합성청", NOW.plusDays(2)),
        )
    }

    @Test
    fun `예측이 있는 공고를 업무와 검색어와 맞춤 조건으로 고른다`() {
        for (id in 1L..4L) insertNotice(id, baseAmount = id * 1_000)
        store.saveAll((1L..4L).map { forecastOf(it) })
        jdbc.update("UPDATE bid_notices SET notice_name = '합성 도로 포장', contract_method = 'LIMITED' WHERE id = 1")
        jdbc.update("UPDATE bid_notices SET demand_agency_name = '합성도로공사' WHERE id = 2")
        jdbc.update("UPDATE bid_notices SET notice_name = '합성 도로 점검', bid_type = 'SERVICE' WHERE id = 3")
        jdbc.update("UPDATE bid_notice_base_amounts SET scope = 'CLASSIFICATION', bid_classification_no = '1' WHERE bid_notice_id = 3")
        // 공고 목록에서는 찾던 공고가 취소됐다고 알려 주지만, 여기에는 투찰할 수 있는 공고만 올린다.
        jdbc.update("UPDATE bid_notices SET notice_name = '합성 도로 청소', status = 'CANCELLED' WHERE id = 4")

        assertThat(idsOf(findForecastNotices(keyword = "도로"))).containsExactly(1, 2, 3)
        assertThat(idsOf(findForecastNotices(keyword = "FORECAST-2"))).containsExactly(2)
        assertThat(idsOf(findForecastNotices(keyword = "도로", bidType = BidType.SERVICE))).containsExactly(3)
        val limited = PersonalBidNoticeFilter(contractMethods = setOf(ContractMethod.LIMITED))
        assertThat(idsOf(findForecastNotices(filter = limited))).containsExactly(1)
        val amount = PersonalBidNoticeFilter(amountType = PersonalBidNoticeAmountType.BASE_PRICE, amountMin = 2_000, amountMax = 3_000)
        assertThat(idsOf(findForecastNotices(filter = amount))).containsExactly(2, 3)
        // 맞춤 조건이 공사인데 용역을 고르면 맞는 공고가 없다.
        val construction = PersonalBidNoticeFilter(bidTypes = setOf(BidType.CONSTRUCTION))
        assertThat(findForecastNotices(filter = construction, bidType = BidType.SERVICE).totalElements).isZero()
    }

    @Test
    fun `예측이 있는 공고를 유리한 순서로 세우고 쪽을 나눈다`() {
        for (id in 1L..4L) insertNotice(id, bidEndDate = NOW.plusDays(5 - id))
        store.saveAll(
            listOf(
                forecastOf(noticeId = 1, firstPlaceProbability = 0.03, averageProbability = 0.01),
                forecastOf(noticeId = 2, firstPlaceProbability = 0.09, averageProbability = 0.06),
                forecastOf(noticeId = 3, firstPlaceProbability = 0.04, averageProbability = 0.02),
                forecastOf(noticeId = 4, firstPlaceProbability = 0.03, averageProbability = 0.01),
            ),
        )

        // 배율과 확률이 같으면 먼저 마감하는 공고가 앞선다.
        assertThat(idsOf(findForecastNotices(sort = BidForecastListSort.AVERAGE_MULTIPLE))).containsExactly(4, 1, 3, 2)
        assertThat(idsOf(findForecastNotices(sort = BidForecastListSort.FIRST_PLACE_PROBABILITY))).containsExactly(2, 3, 4, 1)
        assertThat(idsOf(findForecastNotices(sort = BidForecastListSort.CLOSING_SOON))).containsExactly(4, 3, 2, 1)
        val secondPage = findForecastNotices(page = 1, size = 3)
        assertThat(idsOf(secondPage)).containsExactly(1)
        assertThat(secondPage.totalElements).isEqualTo(4)
        val beyond = findForecastNotices(page = Int.MAX_VALUE, size = 100)
        assertThat(beyond).isEqualTo(BidForecastNoticePageReadModel(emptyList(), totalElements = 4))
    }

    private fun findForecastNotices(
        bidType: BidType? = null,
        keyword: String? = null,
        filter: PersonalBidNoticeFilter = PersonalBidNoticeFilter.empty(),
        sort: BidForecastListSort = BidForecastListSort.CLOSING_SOON,
        page: Int = 0,
        size: Int = 20,
    ) = forecastNotices.findPage(BidForecastNoticePageQuery(NOW, bidType, keyword, filter, sort, page, size))

    private fun idsOf(page: BidForecastNoticePageReadModel) = page.notices.map { it.bidNoticeId }

    private fun savedRate() =
        jdbc.queryForObject("SELECT recommended_rate FROM bid_notice_rate_forecasts WHERE NOT is_backtest", Int::class.java)

    private fun findDue() = source.findDueNotices(NOW, generatedBefore = NOW).map { it.bidNoticeId }

    private fun insertOpening(
        id: Long,
        openedAt: OffsetDateTime,
        reservePriceRange: Int? = 3,
        isCalculated: Boolean = true,
        lowerLimitRate: String = "87.745",
        bidType: String = "CONSTRUCTION",
    ) {
        val bids = listOf(Bid(bidderId = null, rate = 995_000), Bid(bidderId = null, rate = 1_002_500))
        fixture.insertOpening(id, openedAt, bids, reservePriceRange = reservePriceRange, bidType = bidType, isCalculated = isCalculated)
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

    private fun insertNotice(
        id: Long,
        bidEndDate: OffsetDateTime? = NOW.plusDays(1),
        openDate: OffsetDateTime? = NOW.plusDays(1),
        isPublished: Boolean = true,
        status: String = "NORMAL",
        priceMethod: String = "복수예가",
        lowerLimitRate: String = "87.745",
        baseAmount: Long = 1_000,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notices
                (id, bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, bid_end_date, open_date, price_decision_method_name,
                 lower_bound_rate)
            VALUES (?, 'FORECAST-' || ?, '000', '예측할 공고', 'CONSTRUCTION', ?, ?, ?, ?, ?::numeric)
            """,
            id,
            id,
            status,
            bidEndDate,
            openDate,
            priceMethod,
            lowerLimitRate,
        )
        insertBaseAmount(noticeId = id, amount = baseAmount)
        if (isPublished) jdbc.update("INSERT INTO bid_notice_user_publications (bid_notice_id, published_at) VALUES (?, now())", id)
    }

    private fun insertNextRound(
        id: Long,
        of: Long,
        status: String = "NORMAL",
    ) {
        insertNotice(id, status = status)
        jdbc.update("UPDATE bid_notices SET bid_ntce_no = 'FORECAST-' || ?, bid_ntce_ord = '001' WHERE id = ?", of, id)
    }

    private fun announceResult(noticeId: Long) {
        jdbc.update(
            "INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status) VALUES (?, '1', '000', 'AWARDED')",
            noticeId,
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
        isBacktest: Boolean = false,
        generatedAt: OffsetDateTime = NOW,
        reservePriceRange: Int = 3,
        firstPlaceProbability: Double = 0.03,
        averageProbability: Double = 0.02,
        similarOpeningCount: Int = 700,
    ) = BidForecastSaveCommand(
        bidNoticeId = noticeId,
        isBacktest = isBacktest,
        reservePriceRange = reservePriceRange,
        forecast =
            RateForecast(
                recommendedRate = rate,
                firstPlaceProbability = firstPlaceProbability,
                averageProbability = averageProbability,
                companyCount = 50,
                companyCountLow = 30,
                companyCountHigh = 90,
                similarOpeningCount = similarOpeningCount,
                firstPlaceChances = DoubleArray(120) { it / 2.0 },
                companyShares = DoubleArray(60) { it.toDouble() },
                learnedFrom = NOW.minusDays(60).toInstant(),
                learnedUntil = NOW.minusDays(1).toInstant(),
            ),
        generatedAt = generatedAt,
    )

    private companion object {
        /** 예측을 저장할 때 데이터베이스의 현재 시각으로 마감을 가리므로 실제 시각을 쓴다. */
        private val NOW = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS)
        private val CLOSED_AT = NOW.minusDays(1).minusHours(2)
    }
}
