package kr.co.mate.mate_api.adapter.out.persistence.bid.classification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation.Companion.BID_NOTICE_ID
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.baseamount.AdminBidNoticeBaseAmountSummaryPort
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogQueryPort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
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
class BidNoticeClassificationCanonicalPersistenceTest {
    @Autowired
    private lateinit var summaryPort: AdminBidNoticeBaseAmountSummaryPort

    @Autowired
    private lateinit var catalogPort: BidNoticeClassificationCatalogQueryPort

    @Autowired
    private lateinit var observationRelation: BidNoticeClassificationObservationRelation

    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @ParameterizedTest(name = "비canonical identity={0}")
    @ValueSource(strings = ["00", "01", "", "분류"])
    @DisplayName("DB가 허용한 비canonical observation은 관리자 summary와 단건 catalog에서 C006이다")
    fun nonCanonicalPurchaseItemObservation_throwsConsistencyError(identity: String) {
        val noticeId = insertNotice()
        insertPurchaseItemObservation(noticeId, identity)

        assertConsistencyError { summaryPort.findByBidNoticeIds(setOf(noticeId)) }
        assertConsistencyError { catalogPort.findByBidNoticeId(noticeId) }
    }

    @Test
    @DisplayName("물품 분류 0은 공개 catalog에 포함된다")
    fun zeroObservation_isIncludedInCatalog() {
        val noticeId = insertNotice()
        insertPurchaseItemObservation(noticeId, "0")
        assertThat(requireNotNull(catalogPort.findByBidNoticeId(noticeId)).items.map { it.bidClsfcNo })
            .containsExactly("0")
    }

    @Test
    @DisplayName("공사 결과 0은 관리자 summary와 classification observation에서 제외한다")
    fun constructionZeroResult_isExcludedFromSummaryAndObservation() {
        val constructionId = insertNotice("CONSTRUCTION-ZERO", BidType.CONSTRUCTION)
        insertResult(constructionId, "0")

        val summary = summaryPort.findByBidNoticeIds(setOf(constructionId)).getValue(constructionId)
        val observedNoticeIds = observedNoticeIds(setOf(constructionId))

        assertThat(summary.knownClassificationCount).isZero()
        assertThat(observedNoticeIds).isEmpty()
    }

    @Test
    @DisplayName("공사 0과 물품 용역 분류가 섞여도 관리자 summary는 물품 용역만 집계한다")
    fun mixedResultIdentities_countOnlyGoodsAndServiceClassifications() {
        val constructionId = insertNotice("MIXED-CONSTRUCTION", BidType.CONSTRUCTION)
        val goodsId = insertNotice("MIXED-GOODS", BidType.GOODS)
        val serviceId = insertNotice("MIXED-SERVICE", BidType.SERVICE)
        insertResult(constructionId, "0")
        insertResult(goodsId, "2")
        insertResult(goodsId, "10", "002")
        insertResult(serviceId, "3")
        val noticeIds = setOf(constructionId, goodsId, serviceId)

        val summaries = summaryPort.findByBidNoticeIds(noticeIds)
        val observedNoticeIds = observedNoticeIds(noticeIds)
        val allActiveObservedNoticeIds = observedNoticeIds()

        assertThat(summaries.getValue(constructionId).knownClassificationCount).isZero()
        assertThat(summaries.getValue(goodsId).knownClassificationCount).isEqualTo(2)
        assertThat(summaries.getValue(serviceId).knownClassificationCount).isEqualTo(1)
        assertThat(observedNoticeIds).containsExactlyInAnyOrder(goodsId, serviceId)
        assertThat(allActiveObservedNoticeIds).containsExactlyInAnyOrder(goodsId, serviceId)
    }

    private fun observedNoticeIds(): Set<Long> {
        val observations = observationRelation.table()
        val bidNoticeId = requireNotNull(observations.field(BID_NOTICE_ID, Long::class.java))
        return dsl
            .select(bidNoticeId)
            .from(observations)
            .fetch(bidNoticeId)
            .toSet()
    }

    private fun observedNoticeIds(noticeIds: Set<Long>): Set<Long> {
        val observations = observationRelation.table(noticeIds)
        val bidNoticeId = requireNotNull(observations.field(BID_NOTICE_ID, Long::class.java))
        return dsl
            .select(bidNoticeId)
            .from(observations)
            .fetch(bidNoticeId)
            .toSet()
    }

    private fun insertNotice(
        key: String = "CANONICAL-DB",
        bidType: BidType = BidType.GOODS,
    ): Long =
        id(
            "INSERT INTO bid_notices " +
                "(bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, updated_at) " +
                "VALUES (?, '000', 'canonical DB test', ?, 'NORMAL', ?) RETURNING id",
            key,
            bidType.name,
            NOW,
        )

    private fun insertResult(
        noticeId: Long,
        identity: String,
        rebidNo: String = "001",
    ) {
        jdbcTemplate.update(
            "INSERT INTO bid_notice_results " +
                "(bid_notice_id, bid_clsfc_no, rbid_no, result_status, planned_open_at, actual_open_at, created_at) " +
                "VALUES (?, ?, ?, 'OPENED', ?, ?, ?)",
            noticeId,
            identity,
            rebidNo,
            NOW,
            NOW,
            NOW,
        )
    }

    private fun insertPurchaseItemObservation(
        noticeId: Long,
        identity: String,
    ) {
        val runId =
            id(
                "INSERT INTO nara_collection_runs " +
                    "(collection_run_key, collection_mode, window_start, window_end, status, started_at) " +
                    "VALUES ('CANONICAL-DB-RUN', 'INCREMENTAL', ?, ?, 'COMPLETED', ?) RETURNING id",
                NOW.minusHours(1),
                NOW,
                NOW.minusHours(1),
            )
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations " +
                "(collection_run_id, operation, status, updated_at) VALUES (?, 'PURCHASE_ITEM', 'COMPLETED', ?)",
            runId,
            NOW,
        )
        val targetId =
            id(
                "INSERT INTO bid_notice_purchase_item_collection_targets " +
                    "(collection_run_id, bid_notice_id, business_type, direct_request_key, outcome, resolved_at, apply_result) " +
                    "VALUES (?, ?, 'GOODS', 'CANONICAL-DB-TARGET', 'SOURCE_RECEIVED', ?, 'APPLIED') RETURNING id",
                runId,
                noticeId,
                NOW,
            )
        val jobId =
            id(
                "INSERT INTO nara_source_payload_processing_jobs " +
                    "(payload_type, request_key, collection_run_id, collection_operation, page_no, status, query_type, " +
                    "business_type, item_count, succeeded_item_count, failed_item_count, excluded_item_count, " +
                    "processing_attempt_count, updated_at) " +
                    "VALUES ('PURCHASE_ITEM', 'CANONICAL-DB-JOB', ?, 'PURCHASE_ITEM', 1, 'PROCESSED', " +
                    "'BID_NOTICE_NO', 'GOODS', 1, 1, 0, 0, 1, ?) RETURNING id",
                runId,
                NOW,
            )
        val payloadId =
            id(
                "INSERT INTO bid_notice_purchase_item_source_payloads " +
                    "(processing_job_id, request_key, source, source_operation, collection_mode, request_params, " +
                    "payload_json, fetched_at, collection_run_id, collection_operation, business_type, query_type, " +
                    "page_no, collection_target_id, target_page_count, item_count) " +
                    "VALUES (?, 'CANONICAL-DB-PAYLOAD', 'NARA', 'GET_PRCHS_PROD_INFO', 'INCREMENTAL', '{}'::jsonb, " +
                    "'{}'::jsonb, ?, ?, 'PURCHASE_ITEM', 'GOODS', 'BID_NOTICE_NO', 1, ?, 1, 1) RETURNING id",
                jobId,
                NOW,
                runId,
                targetId,
            )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_purchase_item_target_payloads (target_id, source_payload_id) VALUES (?, ?)",
            targetId,
            payloadId,
        )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_purchase_items " +
                "(bid_notice_id, bid_clsfc_no, product_sequence_no, last_source_payload_id, last_target_id, created_at) " +
                "VALUES (?, ?, 1, ?, ?, ?)",
            noticeId,
            identity,
            payloadId,
            targetId,
            NOW,
        )
    }

    private fun assertConsistencyError(action: () -> Unit) {
        val exception = assertThrows<MateException>(action)

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        assertThat(exception.errorCode.code).isEqualTo("C006")
    }

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbcTemplate.queryForObject(sql, Long::class.java, *args))

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-19T09:00:00+09:00")
    }
}
