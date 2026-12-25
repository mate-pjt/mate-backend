package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionSourcePort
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
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidPriceConditionPersistenceAdapterTest {
    @Autowired
    private lateinit var port: BidPriceConditionSourcePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        // 수집 원문·작업 행은 이 조회가 읽지 않으므로 이 transaction 안에서만 참조 검사를 끄고 넣는다.
        jdbc.execute("SET LOCAL session_replication_role = replica")
    }

    @Test
    fun `공고의 하한율과 추정가격, 기초금액을 분류마다 읽고 0원은 비워 둔다`() {
        val noticeId = insertNotice("GOODS")
        insertBaseAmount(noticeId, classificationNo = "2", amount = "20.5", cost = null)
        insertBaseAmount(noticeId, classificationNo = "1", amount = "10", cost = 0)
        insertBaseAmount(noticeId, classificationNo = "3", amount = "0", cost = null)
        insertBaseAmount(noticeId, classificationNo = "4", amount = "40", cost = null, isDeleted = true)
        // 구매품목에서만 확인된 분류는 아직 기초금액이 없다.
        jdbc.update(
            """
            INSERT INTO bid_notice_purchase_items (bid_notice_id, bid_clsfc_no, product_sequence_no, last_source_payload_id, last_target_id)
            VALUES (?, '5', 1, 1, 1)
            """,
            noticeId,
        )
        val construction = insertNotice("CONSTRUCTION")

        val sources = port.findAll(listOf(noticeId, construction, 0))

        assertThat(sources.keys).containsExactlyInAnyOrder(noticeId, construction)
        assertThat(sources.getValue(construction).baseAmounts).containsExactly(null)
        val source = sources.getValue(noticeId)
        assertThat(source.businessType).isEqualTo(BidType.GOODS)
        assertThat(source.usesReservePrices).isTrue()
        assertThat(source.estimatedPrice).isEqualTo(900)
        assertThat(source.lowerLimitRate).isEqualByComparingTo("80.495")
        assertThat(source.aValue).isEqualByComparingTo("0")
        assertThat(source.baseAmounts).hasSize(4)
        val published = source.baseAmounts.filterNotNull()
        assertThat(published.map { it.amount?.toDouble() }).containsExactlyInAnyOrder(10.0, 20.5, null)
        assertThat(published).allSatisfy {
            assertThat(it.pureConstructionCost).isNull()
            assertThat(it.reservePriceRangeBeginRate).isEqualByComparingTo("-2")
            assertThat(it.reservePriceRangeEndRate).isEqualByComparingTo("2")
        }
    }

    @Test
    fun `공사는 A값, 순공사원가, 투찰 마감을 함께 읽고 지운 공고는 찾지 않는다`() {
        val noticeId = insertNotice("CONSTRUCTION")
        insertBaseAmount(noticeId, classificationNo = null, amount = "1000", cost = 700)

        assertThat(port.findAll(listOf(noticeId)).getValue(noticeId).aValue).isNull()
        jdbc.update(
            "INSERT INTO bid_notice_a_values (bid_notice_id, acquisition_status, is_applicable) VALUES (?, 'NOT_APPLICABLE', false)",
            noticeId,
        )

        val source = port.findAll(listOf(noticeId)).getValue(noticeId)
        assertThat(source.aValue).isEqualByComparingTo("0")
        assertThat(source.baseAmounts.single()?.pureConstructionCost).isEqualByComparingTo("700")
        assertThat(source.closesAt).isNull()
        jdbc.update("UPDATE bid_notices SET open_date = ? WHERE id = ?", CLOSES_AT.plusHours(1), noticeId)
        assertThat(port.findAll(listOf(noticeId)).getValue(noticeId).closesAt).isEqualTo(CLOSES_AT.plusHours(1))
        jdbc.update("UPDATE bid_notices SET bid_end_date = ? WHERE id = ?", CLOSES_AT, noticeId)
        assertThat(port.findAll(listOf(noticeId)).getValue(noticeId).closesAt).isEqualTo(CLOSES_AT)
        jdbc.update("UPDATE bid_notices SET deleted_at = now() WHERE id = ?", noticeId)
        assertThat(port.findAll(listOf(noticeId))).isEmpty()
        assertThat(port.findAll(emptyList())).isEmpty()
    }

    private fun insertNotice(businessType: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO bid_notices
                    (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, lower_bound_rate, estimated_price,
                     price_decision_method_name)
                VALUES (left(gen_random_uuid()::text, 20), '000', '투찰가 계산', ?, 'NORMAL', 80.495, 900, '복수예가') RETURNING id
                """,
                Long::class.java,
                businessType,
            ),
        )

    private fun insertBaseAmount(
        noticeId: Long,
        classificationNo: String?,
        amount: String,
        cost: Long?,
        isDeleted: Boolean = false,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_base_amounts
                (bid_notice_id, scope, bid_classification_no, base_amount, pure_construction_cost,
                 reserve_price_range_begin_rate, reserve_price_range_end_rate, source_input_at, source_payload_id, deleted_at)
            VALUES (?, ?, ?, ?::numeric, ?, -2, 2, now(), 1, CASE WHEN ? THEN now() END)
            """,
            noticeId,
            if (classificationNo == null) "NOTICE" else "CLASSIFICATION",
            classificationNo,
            amount,
            cost,
            isDeleted,
        )
    }

    private companion object {
        private val CLOSES_AT = OffsetDateTime.parse("2026-12-20T02:00:00Z")
    }
}
