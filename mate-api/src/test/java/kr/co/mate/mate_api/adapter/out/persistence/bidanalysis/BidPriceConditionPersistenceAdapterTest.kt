package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel.BaseAmount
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
import java.math.BigDecimal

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

        val source = requireNotNull(port.find(noticeId))

        assertThat(source.businessType).isEqualTo(BidType.GOODS)
        assertThat(source.estimatedPrice).isEqualTo(900)
        assertThat(source.lowerLimitRate).isEqualByComparingTo("80.495")
        assertThat(source.aValue).isEqualByComparingTo("0")
        assertThat(source.baseAmounts)
            .usingRecursiveComparison()
            .withComparatorForType(BigDecimal::compareTo, BigDecimal::class.java)
            .isEqualTo(mapOf("1" to baseAmountOf("10"), "2" to baseAmountOf("20.5"), "3" to baseAmountOf(null)))
    }

    @Test
    fun `공사는 A값과 순공사원가를 함께 읽고 지운 공고는 찾지 않는다`() {
        val noticeId = insertNotice("CONSTRUCTION")
        insertBaseAmount(noticeId, classificationNo = null, amount = "1000", cost = 700)

        assertThat(requireNotNull(port.find(noticeId)).aValue).isNull()
        jdbc.update(
            "INSERT INTO bid_notice_a_values (bid_notice_id, acquisition_status, is_applicable) VALUES (?, 'NOT_APPLICABLE', false)",
            noticeId,
        )

        val source = requireNotNull(port.find(noticeId))
        assertThat(source.aValue).isEqualByComparingTo("0")
        assertThat(source.baseAmounts.getValue(null).pureConstructionCost).isEqualByComparingTo("700")
        jdbc.update("UPDATE bid_notices SET deleted_at = now() WHERE id = ?", noticeId)
        assertThat(port.find(noticeId)).isNull()
    }

    private fun baseAmountOf(amount: String?) = BaseAmount(amount?.let(::BigDecimal), null, BigDecimal("-2"), BigDecimal("2"))

    private fun insertNotice(businessType: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, lower_bound_rate, estimated_price)
                VALUES (left(gen_random_uuid()::text, 20), '000', '투찰가 계산', ?, 'NORMAL', 80.495, 900) RETURNING id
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
}
