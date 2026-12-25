package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.ReservePrice
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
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
class BidOpeningSourcePersistenceAdapterTest {
    @Autowired
    private lateinit var port: BidOpeningSourcePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        // 수집 원문·작업 행은 이 조회가 읽지 않으므로 이 transaction 안에서만 참조 검사를 끄고 넣는다.
        jdbc.execute("SET LOCAL session_replication_role = replica")
    }

    @Test
    fun `공사 회차의 하한율과 A값, 순공사원가, 예비가격, 참여업체를 한 번에 읽는다`() {
        val noticeId = insertNotice("CONSTRUCTION")
        val resultId = insertResult(noticeId)
        insertAValue(noticeId, "PUBLISHED", isApplicable = true)
        insertBaseAmount(noticeId, classificationNo = null, cost = 700)
        insertBaseAmount(noticeId, classificationNo = "1", cost = 800)
        insertBaseAmount(noticeId, classificationNo = "2", cost = 900)
        insertReservePrice(resultId, number = 2, price = "200.50", isDrawn = true, drawCount = 7)
        insertReservePrice(resultId, number = 1, price = "100")
        insertReservePrice(resultId, number = 3, price = "300", isDeleted = true)
        val bidderId = id("INSERT INTO bid_opening_bidders (business_number) VALUES ('9990000001') RETURNING id")
        insertParticipant(resultId, order = 1, rank = "1", name = "가", amount = "95.5", remark = "정상", businessNo = "999-00-00001")
        insertParticipant(resultId, order = 2, rank = null, name = "나", amount = null, remark = "서류미제출")
        insertParticipant(resultId, order = 3, rank = "2", name = "지운 업체", amount = "99", remark = "정상", isDeleted = true)
        insertParticipant(resultId, order = 4, rank = "3", name = "다", amount = "99", remark = "정상", businessNo = "9990000002")

        val source = requireNotNull(port.find(noticeId, resultId))

        assertThat(source.lowerLimitRate).isEqualByComparingTo("89.745")
        assertThat(source.baseAmount).isEqualByComparingTo("1000")
        assertThat(source.plannedPrice).isEqualByComparingTo("990.25")
        // 포함하기로 한 항목 30 + 12만 더한다.
        assertThat(source.aValue).isEqualByComparingTo("42")
        assertThat(source.baseConstructionCost).isEqualByComparingTo("800")
        assertThat(source.plannedConstructionCost).isEqualByComparingTo("792")
        assertThat(source.reservePrices)
            .containsExactly(ReservePrice(1, BigDecimal("100.00"), false, null), ReservePrice(2, BigDecimal("200.50"), true, 7))
        assertThat(source.participants.map { Triple(it.openingRank, it.companyName, it.resultRemark) })
            .containsExactly(Triple(1, "가", "정상"), Triple(null, "나", "서류미제출"), Triple(3, "다", "정상"))
        assertThat(source.participants.map { it.bidAmount }).containsExactly(BigDecimal("95.50"), null, BigDecimal("99.00"))
        assertThat(source.participants.map { it.businessNumber }).containsExactly("9990000001", null, "9990000002")
        // 개찰 분석을 저장한 적이 있는 업체만 투찰 성적을 볼 ID가 있다.
        assertThat(source.participants.map { it.bidderId }).containsExactly(bidderId.toInt(), null, null)
    }

    @ParameterizedTest(name = "{0} {1} → {2}")
    @CsvSource(
        "CONSTRUCTION, NOT_APPLICABLE, false, 0",
        "CONSTRUCTION, RECHECK_EXHAUSTED, , ",
        "CONSTRUCTION, , , ",
        "GOODS, , , 0",
    )
    fun `A값을 확인하지 못한 공사만 값이 비어 있다`(
        businessType: String,
        acquisitionStatus: String?,
        isApplicable: Boolean?,
        expected: BigDecimal?,
    ) {
        val noticeId = insertNotice(businessType)
        val resultId = insertResult(noticeId)
        if (acquisitionStatus != null) insertAValue(noticeId, acquisitionStatus, isApplicable)

        assertThat(requireNotNull(port.find(noticeId, resultId)).aValue).isEqualTo(expected)
    }

    @Test
    fun `공사가 아니면 순공사원가가 저장돼 있어도 쓰지 않는다`() {
        val noticeId = insertNotice("GOODS")
        val resultId = insertResult(noticeId)
        insertBaseAmount(noticeId, classificationNo = null, cost = 700)

        val source = requireNotNull(port.find(noticeId, resultId))

        assertThat(source.baseConstructionCost).isNull()
        assertThat(source.plannedConstructionCost).isNull()
    }

    @Test
    fun `다른 공고의 회차와 지운 공고나 회차는 찾지 않는다`() {
        val noticeId = insertNotice("GOODS")
        val resultId = insertResult(noticeId)
        val otherNoticeId = insertNotice("GOODS")
        val deletedResultId = insertResult(otherNoticeId)
        jdbc.update("UPDATE bid_notice_results SET deleted_at = now() WHERE id = ?", deletedResultId)

        assertThat(port.find(otherNoticeId, resultId)).isNull()
        assertThat(port.find(otherNoticeId, deletedResultId)).isNull()
        jdbc.update("UPDATE bid_notices SET deleted_at = now() WHERE id = ?", noticeId)
        assertThat(port.find(noticeId, resultId)).isNull()
    }

    private fun insertNotice(businessType: String): Long =
        id(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, lower_bound_rate)
            VALUES (left(gen_random_uuid()::text, 20), '000', '개찰 분석', ?, 'NORMAL', 89.745) RETURNING id
            """,
            businessType,
        )

    private fun insertResult(noticeId: Long): Long =
        id(
            """
            INSERT INTO bid_notice_results
                (bid_notice_id, bid_clsfc_no, rbid_no, result_status, base_amount, planned_price, planned_price_pure_construction_cost)
            VALUES (?, '1', '000', 'OPENED', 1000, 990.25, 792) RETURNING id
            """,
            noticeId,
        )

    private fun insertAValue(
        noticeId: Long,
        acquisitionStatus: String,
        isApplicable: Boolean?,
    ) {
        val aValueId =
            id(
                "INSERT INTO bid_notice_a_values (bid_notice_id, acquisition_status, is_applicable) VALUES (?, ?, ?) RETURNING id",
                noticeId,
                acquisitionStatus,
                isApplicable,
            )
        listOf(30 to true, 12 to true, 500 to false).forEachIndexed { index, (amount, isIncluded) ->
            jdbc.update(
                """
                INSERT INTO bid_notice_a_value_components
                    (a_value_id, component_definition_id, amount, included, source_payload_id, source_operation, source_at, source_item_index)
                VALUES (?, ?, ?, ?, 1, 'A_VALUE', now(), 0)
                """,
                aValueId,
                index + 1,
                amount,
                isIncluded,
            )
        }
    }

    private fun insertBaseAmount(
        noticeId: Long,
        classificationNo: String?,
        cost: Long,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_base_amounts
                (bid_notice_id, scope, bid_classification_no, base_amount, pure_construction_cost, source_input_at, source_payload_id)
            VALUES (?, ?, ?, 1000, ?, now(), 1)
            """,
            noticeId,
            if (classificationNo == null) "NOTICE" else "CLASSIFICATION",
            classificationNo,
            cost,
        )
    }

    private fun insertReservePrice(
        resultId: Long,
        number: Int,
        price: String,
        isDrawn: Boolean? = null,
        drawCount: Int? = null,
        isDeleted: Boolean = false,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_result_reserve_prices
                (bid_result_id, sequence_no, candidate_price, selected, draw_count,
                 last_source_payload_id, last_target_id, source_operation, deleted_at)
            VALUES (?, ?, ?::numeric, ?, ?, 1, 1, 'GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL', CASE WHEN ? THEN now() END)
            """,
            resultId,
            number,
            price,
            isDrawn,
            drawCount,
            isDeleted,
        )
    }

    private fun insertParticipant(
        resultId: Long,
        order: Int,
        rank: String?,
        name: String,
        amount: String?,
        remark: String,
        isDeleted: Boolean = false,
        businessNo: String? = null,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_result_participants
                (bid_result_id, source_row_order, opening_rank, participant_name, bid_amount, result_remark, participant_business_no,
                 last_source_payload_id, last_target_id, source_operation, deleted_at)
            VALUES (?, ?, ?, ?, ?::numeric, ?, ?, 1, 1, 'GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT', CASE WHEN ? THEN now() END)
            """,
            resultId,
            order,
            rank,
            name,
            amount,
            remark,
            businessNo,
            isDeleted,
        )
    }

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbc.queryForObject(sql, Long::class.java, *args))
}
