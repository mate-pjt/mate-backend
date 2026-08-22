package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidNoticeResultCollectionFactsReaderTest {
    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var dsl: org.jooq.DSLContext

    @Test
    fun `notice-wide NO_DATA와 exact 실패를 합성하고 미귀속 실패는 분류에서 격리한다`() {
        val fixture = fixture()
        addFailure(fixture.widePayloadId, fixture.wideTargetId, fixture.noticeId, 0, "99")
        addFailure(fixture.widePayloadId, null, null, 1, null)
        val windowPayloadId = payload(fixture.runId, null, "WINDOW", "PROCESSED")
        addFailure(windowPayloadId, null, fixture.noticeId, 0, null)
        val queryCount = AtomicInteger()
        val reader = countingReader(queryCount)

        val snapshot = reader.readByClassification(mapOf(fixture.noticeId to setOf("1", "2"))).getValue(fixture.noticeId)

        assertThat(queryCount.get()).isLessThanOrEqualTo(4)
        assertThat(snapshot.classifications.keys).containsExactlyInAnyOrder("1", "2")
        val classOne = snapshot.classifications.getValue("1")
        assertThat(classOne.requestExists).isTrue()
        assertThat(classOne.hasSuccessfulEvidence).isTrue()
        assertThat(classOne.hasNoDataEvidence).isTrue()
        assertThat(classOne.hasFailureEvidence).isFalse()
        assertThat(classOne.collectionFacts.currentAttemptMatchesContent).isTrue()
        assertThat(
            classOne.collectionFacts.sourceJobStatus,
        ).isEqualTo(kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus.PROCESSED)
        val classTwo = snapshot.classifications.getValue("2")
        assertThat(classTwo.requestExists).isTrue()
        assertThat(classTwo.hasSuccessfulEvidence).isTrue()
        assertThat(classTwo.hasNoDataEvidence).isTrue()
        assertThat(classTwo.hasFailureEvidence).isTrue()
        assertThat(classTwo.collectionFacts.currentAttemptMatchesContent).isFalse()
        assertThat(classTwo.collectionFacts.sourceJobStatus)
            .isEqualTo(kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
        assertThat(snapshot.notice.hasCurrentFailure).isFalse()
        assertThat(snapshot.hasUnattributedOrOutOfCatalogFailure).isTrue()
    }

    @Test
    fun `구조적으로 증명된 notice-wide null failure만 모든 canonical 분류에 적용한다`() {
        val fixture = fixture()
        addFailure(fixture.widePayloadId, fixture.wideTargetId, fixture.noticeId, 0, null)

        val snapshot =
            BidNoticeResultCollectionFactsReader(dsl)
                .readByClassification(
                    mapOf(fixture.noticeId to setOf("1", "2")),
                ).getValue(fixture.noticeId)

        assertThat(snapshot.classifications.values).allSatisfy {
            assertThat(it.hasSuccessfulEvidence).isTrue()
            assertThat(it.hasFailureEvidence).isTrue()
        }
        assertThat(snapshot.hasUnattributedOrOutOfCatalogFailure).isFalse()
    }

    @Test
    fun `이전 run의 미귀속 실패는 최신 run facts에 포함하지 않는다`() {
        val oldRunId = run("OLD")
        val noticeId = notice()
        val oldPayloadId = payload(oldRunId, null, "WINDOW", "PROCESSED")
        addFailure(oldPayloadId, null, noticeId, 0, null)
        val latestRunId = run("LATEST")
        target(latestRunId, noticeId, null, "SUMMARY", SUMMARY_OPERATION, "NO_DATA")

        val snapshot =
            BidNoticeResultCollectionFactsReader(dsl)
                .readByClassification(
                    mapOf(noticeId to setOf("1")),
                ).getValue(noticeId)

        assertThat(snapshot.notice.hasCurrentFailure).isFalse()
        assertThat(snapshot.classifications.getValue("1").hasFailureEvidence).isFalse()
        assertThat(snapshot.hasUnattributedOrOutOfCatalogFailure).isFalse()
    }

    @Test
    fun `target 없는 최신 WINDOW exact 실패 run은 이전 target 성공을 current facts에서 제외한다`() {
        val oldRunId = run("OLD-TARGET-SUCCESS")
        val noticeId = notice()
        val oldTargetId = target(oldRunId, noticeId, null, "SUMMARY", SUMMARY_OPERATION, "NO_DATA")
        payload(oldRunId, oldTargetId, "BID_NOTICE", "PROCESSED")
        val latestRunId = run("LATEST-TARGETLESS-FAILURE")
        val latestPayloadId = payload(latestRunId, null, "WINDOW", "PARTIALLY_PROCESSED")
        addFailure(latestPayloadId, null, noticeId, 0, "1")
        val queryCount = AtomicInteger()

        val facts =
            countingReader(queryCount)
                .readByClassification(mapOf(noticeId to setOf("1")))
                .getValue(noticeId)
                .classifications
                .getValue("1")

        assertThat(queryCount.get()).isLessThanOrEqualTo(4)
        assertThat(facts.requestExists).isTrue()
        assertThat(facts.hasSuccessfulEvidence).isFalse()
        assertThat(facts.hasNoDataEvidence).isFalse()
        assertThat(facts.hasFailureEvidence).isTrue()
        assertThat(facts.collectionFacts.currentAttemptMatchesContent).isFalse()
        assertThat(facts.collectionFacts.sourceJobStatus)
            .isEqualTo(kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus.FAILED)
    }

    @Test
    fun `같은 최신 targetless WINDOW run의 exact 성공과 실패는 partial current facts로 합성한다`() {
        val runId = run("TARGETLESS-MIXED")
        val noticeId = notice()
        val resultId =
            id(
                "INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status) VALUES (?, '1', '001', 'OPENED') RETURNING id",
                noticeId,
            )
        val payloadId = payload(runId, null, "WINDOW", "PARTIALLY_PROCESSED")
        sourceState(resultId, payloadId, "HAS_ROWS")
        addFailure(payloadId, null, noticeId, 0, "1")
        val queryCount = AtomicInteger()

        val facts =
            countingReader(queryCount)
                .readByClassification(mapOf(noticeId to setOf("1")))
                .getValue(noticeId)
                .classifications
                .getValue("1")

        assertThat(queryCount.get()).isLessThanOrEqualTo(4)
        assertThat(facts.requestExists).isTrue()
        assertThat(facts.hasSuccessfulEvidence).isTrue()
        assertThat(facts.hasFailureEvidence).isTrue()
        assertThat(facts.collectionFacts.currentAttemptMatchesContent).isFalse()
        assertThat(facts.collectionFacts.sourceJobStatus)
            .isEqualTo(kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
    }

    @Test
    fun `최신 targetless WINDOW exact 성공만 있으면 current content match로 표시한다`() {
        val runId = run("TARGETLESS-SUCCESS")
        val noticeId = notice()
        val resultId =
            id(
                "INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status) VALUES (?, '1', '001', 'OPENED') RETURNING id",
                noticeId,
            )
        val payloadId = payload(runId, null, "WINDOW", "PROCESSED")
        sourceState(resultId, payloadId, "HAS_ROWS")

        val facts =
            BidNoticeResultCollectionFactsReader(dsl)
                .readByClassification(mapOf(noticeId to setOf("1")))
                .getValue(noticeId)
                .classifications
                .getValue("1")

        assertThat(facts.requestExists).isTrue()
        assertThat(facts.hasSuccessfulEvidence).isTrue()
        assertThat(facts.hasFailureEvidence).isFalse()
        assertThat(facts.collectionFacts.currentAttemptMatchesContent).isTrue()
        assertThat(facts.collectionFacts.sourceJobStatus)
            .isEqualTo(kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus.PROCESSED)
    }

    @Test
    fun `active result만 있고 최신 target이 없으면 content 성공과 current attempt를 분리한다`() {
        val noticeId = notice()
        id(
            "INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status) VALUES (?, '1', '001', 'OPENED') RETURNING id",
            noticeId,
        )
        val queryCount = AtomicInteger()

        val snapshot = countingReader(queryCount).readByClassification(mapOf(noticeId to emptySet())).getValue(noticeId)

        assertThat(queryCount.get()).isLessThanOrEqualTo(4)
        assertThat(snapshot.notice.hasResults).isTrue()
        assertThat(snapshot.notice.collectionFacts.requestExists).isFalse()
        assertThat(snapshot.notice.collectionFacts.currentAttemptMatchesContent).isFalse()
        assertThat(snapshot.notice.collectionFacts.lastSuccessfulAt).isNotNull()
        assertThat(snapshot.notice.lastSourceJobStatus).isNull()
    }

    @Test
    fun `current exact external failure는 historical result 성공에 가려지지 않는다`() {
        val runId = run("EXTERNAL")
        val noticeId = notice()
        val resultId =
            id(
                "INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status) VALUES (?, '1', '001', 'OPENED') RETURNING id",
                noticeId,
            )
        val targetId = target(runId, noticeId, resultId, "DETAIL", EXACT_OPERATION, "SOURCE_RECEIVED")
        externalFailure(targetId)

        val facts =
            BidNoticeResultCollectionFactsReader(dsl)
                .readByClassification(mapOf(noticeId to setOf("1")))
                .getValue(noticeId)
                .classifications
                .getValue("1")
                .collectionFacts

        assertThat(facts.sourceJobStatus).isEqualTo(kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus.FAILED)
        assertThat(facts.currentAttemptMatchesContent).isFalse()
        assertThat(facts.currentAttemptHasExternalFailure).isTrue()
        assertThat(facts.lastSuccessfulAt).isNotNull()
        assertThat(BidNoticeResultCollectionFactsReader(dsl).read(setOf(noticeId)).getValue(noticeId).hasCurrentFailure).isTrue()
    }

    @Test
    fun `notice-wide 성공과 processing target이 함께 있으면 current attempt는 완료가 아니다`() {
        val runId = run("INCOMPLETE")
        val noticeId = notice()
        val successTargetId = target(runId, noticeId, null, "SUMMARY", SUMMARY_OPERATION, "NO_DATA")
        payload(runId, successTargetId, "BID_NOTICE", "PROCESSED")
        val processingTargetId = target(runId, noticeId, null, "DETAIL", RESERVE_OPERATION, "SOURCE_RECEIVED")
        payload(runId, processingTargetId, "BID_NOTICE", "PROCESSING", RESERVE_OPERATION)

        val facts =
            BidNoticeResultCollectionFactsReader(dsl)
                .readByClassification(mapOf(noticeId to setOf("1")))
                .getValue(noticeId)
                .classifications
                .getValue("1")
                .collectionFacts

        assertThat(facts.currentAttemptMatchesContent).isFalse()
        assertThat(
            facts.sourceJobStatus,
        ).isEqualTo(kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
    }

    @Test
    fun `기존 notice reader는 분류 snapshot 확장 뒤에도 top-level facts를 유지한다`() {
        val fixture = fixture()

        val facts = BidNoticeResultCollectionFactsReader(dsl).read(setOf(fixture.noticeId)).getValue(fixture.noticeId)

        assertThat(facts.hasResults).isTrue()
        assertThat(facts.collectionFacts.requestExists).isTrue()
        assertThat(
            facts.lastSourceJobStatus,
        ).isEqualTo(kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
    }

    @Test
    fun `기존 notice reader는 target과 active result가 없는 notice key를 반환하지 않는다`() {
        val noticeId = notice()

        val facts = BidNoticeResultCollectionFactsReader(dsl).read(setOf(noticeId))

        assertThat(facts).doesNotContainKey(noticeId)
    }

    @Test
    fun `latest Job FAILED는 legacy status만 실패이고 external boolean은 false다`() {
        val runId = run("JOB-FAILED")
        val noticeId = notice()
        val targetId = target(runId, noticeId, null, "SUMMARY", SUMMARY_OPERATION, "SOURCE_RECEIVED")
        payload(runId, targetId, "BID_NOTICE", "FAILED")

        val facts = BidNoticeResultCollectionFactsReader(dsl).read(setOf(noticeId)).getValue(noticeId)

        assertThat(facts.lastSourceJobStatus).isEqualTo(kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus.FAILED)
        assertThat(facts.hasCurrentFailure).isFalse()
    }

    @Test
    fun `standalone PARTIALLY_PROCESSED target은 raw failure와 partial representative를 유지한다`() {
        val runId = run("JOB-PARTIAL")
        val noticeId = notice()
        val targetId = target(runId, noticeId, null, "SUMMARY", SUMMARY_OPERATION, "SOURCE_RECEIVED")
        payload(runId, targetId, "BID_NOTICE", "PARTIALLY_PROCESSED")

        val facts =
            BidNoticeResultCollectionFactsReader(dsl)
                .readByClassification(mapOf(noticeId to setOf("1")))
                .getValue(noticeId)
                .classifications
                .getValue("1")

        assertThat(facts.hasFailureEvidence).isTrue()
        assertThat(facts.collectionFacts.sourceJobStatus)
            .isEqualTo(kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
        assertThat(facts.collectionFacts.currentAttemptMatchesContent).isFalse()
    }

    @Test
    fun `RESOLVED failure는 current notice와 classification facts에서 제외한다`() {
        val runId = run("RESOLVED")
        val noticeId = notice()
        val targetId = target(runId, noticeId, null, "SUMMARY", SUMMARY_OPERATION, "NO_DATA")
        val payloadId = payload(runId, targetId, "BID_NOTICE", "PROCESSED")
        addFailure(payloadId, targetId, noticeId, 0, "99")
        jdbc.update(
            "UPDATE bid_notice_result_source_failures SET resolution_status='RESOLVED', resolved_at=CURRENT_TIMESTAMP WHERE source_payload_id=?",
            payloadId,
        )

        val snapshot = BidNoticeResultCollectionFactsReader(dsl).readByClassification(mapOf(noticeId to setOf("1"))).getValue(noticeId)

        assertThat(snapshot.notice.hasCurrentFailure).isFalse()
        assertThat(snapshot.classifications.getValue("1").hasFailureEvidence).isFalse()
        assertThat(snapshot.hasUnattributedOrOutOfCatalogFailure).isFalse()
    }

    private fun fixture(): Fixture {
        val runId = run("CURRENT")
        val noticeId = notice()
        val resultId =
            id(
                "INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status) VALUES (?, '2', '001', 'OPENED') RETURNING id",
                noticeId,
            )
        val wideTargetId = target(runId, noticeId, null, "SUMMARY", SUMMARY_OPERATION, "NO_DATA")
        val exactTargetId = target(runId, noticeId, resultId, "DETAIL", EXACT_OPERATION, "SOURCE_RECEIVED")
        val widePayloadId = payload(runId, wideTargetId, "BID_NOTICE", "PROCESSED", SUMMARY_OPERATION)
        payload(runId, exactTargetId, "BID_NOTICE", "PARTIALLY_PROCESSED", EXACT_OPERATION)
        return Fixture(runId, noticeId, wideTargetId, widePayloadId)
    }

    private fun run(key: String): Long {
        val runId =
            id(
                "INSERT INTO nara_collection_runs (collection_run_key, collection_mode, window_start, window_end, status) VALUES (?, 'BACKFILL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'RUNNING') RETURNING id",
                "MAT132-$key-${System.nanoTime()}",
            )
        jdbc.update(
            "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status) VALUES (?, 'BID_RESULT', 'PENDING')",
            runId,
        )
        return runId
    }

    private fun notice(): Long =
        id(
            "INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status) VALUES (?, '000', 'MAT132 facts', 'CONSTRUCTION', 'NORMAL') RETURNING id",
            "M132${System.nanoTime().toString().takeLast(12)}",
        )

    private fun target(
        runId: Long,
        noticeId: Long,
        resultId: Long?,
        stage: String,
        operation: String,
        outcome: String,
    ): Long =
        id(
            "INSERT INTO bid_notice_result_collection_targets (collection_run_id, target_stage, source_operation, bid_notice_id, bid_result_id, business_type, direct_request_key, expected_payload_count, outcome, resolved_at, recheck_phase, selected_next_check_at) VALUES (?, ?, ?, ?, ?, 'CONSTRUCTION', ?, 1, ?, CURRENT_TIMESTAMP, 'OPENING_RESULT', CURRENT_TIMESTAMP) RETURNING id",
            runId,
            stage,
            operation,
            noticeId,
            resultId,
            "MAT132-TARGET-${System.nanoTime()}",
            outcome,
        )

    private fun payload(
        runId: Long,
        targetId: Long?,
        requestScope: String,
        jobStatus: String,
        operation: String = SUMMARY_OPERATION,
    ): Long {
        val requestKey = "MAT132-PAYLOAD-${System.nanoTime()}"
        val itemCount = if (jobStatus in setOf("PROCESSED", "PARTIALLY_PROCESSED")) 2 else 0
        val succeededCount =
            when (jobStatus) {
                "PROCESSED" -> 2
                "PARTIALLY_PROCESSED" -> 1
                else -> 0
            }
        val failedCount = if (jobStatus == "PARTIALLY_PROCESSED") 1 else 0
        val jobId =
            id(
                "INSERT INTO nara_source_payload_processing_jobs (payload_type, request_key, collection_run_id, collection_operation, page_no, status, item_count, succeeded_item_count, failed_item_count, processing_token, processing_started_at) VALUES ('BID_RESULT', ?, ?, 'BID_RESULT', 1, ?, ?, ?, ?, CASE WHEN ?='PROCESSING' THEN '00000000-0000-0000-0000-000000000132'::uuid END, CASE WHEN ?='PROCESSING' THEN CURRENT_TIMESTAMP END) RETURNING id",
                requestKey,
                runId,
                jobStatus,
                itemCount,
                succeededCount,
                failedCount,
                jobStatus,
                jobStatus,
            )
        return id(
            "INSERT INTO bid_notice_result_source_payloads (processing_job_id, request_key, source, source_operation, request_scope, business_type, request_params, payload_json, fetched_at, collection_run_id, collection_operation, page_no, collection_target_id, target_page_count, item_count) VALUES (?, ?, 'NARA', ?, ?, 'CONSTRUCTION', '{}'::jsonb, '{}'::jsonb, CURRENT_TIMESTAMP, ?, 'BID_RESULT', 1, ?, ?, 0) RETURNING id",
            jobId,
            requestKey,
            operation,
            requestScope,
            runId,
            targetId,
            targetId?.let { 1 },
        )
    }

    private fun externalFailure(targetId: Long) {
        val directRequestKey =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT direct_request_key FROM bid_notice_result_collection_targets WHERE id=?",
                    String::class.java,
                    targetId,
                ),
            )
        val failureId =
            id(
                "INSERT INTO bid_notice_result_collection_failure_events (target_id, direct_request_key, failed_page_no, error_type, error_code, error_message, retryable, failed_at) VALUES (?, ?, 1, 'HTTP', 'HTTP_500', 'external failure', true, CURRENT_TIMESTAMP) RETURNING id",
                targetId,
                directRequestKey,
            )
        jdbc.update(
            "UPDATE bid_notice_result_collection_targets SET outcome='EXTERNAL_FAILED', external_failure_event_id=?, resolved_at=CURRENT_TIMESTAMP WHERE id=?",
            failureId,
            targetId,
        )
    }

    private fun sourceState(
        resultId: Long,
        payloadId: Long,
        observationStatus: String,
    ) {
        jdbc.update(
            "INSERT INTO bid_notice_result_source_states (bid_result_id, source_operation, observation_status, source_version_at, content_fingerprint, observed_at, last_normal_observed_at, source_payload_id) VALUES (?, ?, ?, CURRENT_TIMESTAMP, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?)",
            resultId,
            SUMMARY_OPERATION,
            observationStatus,
            "a".repeat(64),
            payloadId,
        )
    }

    private fun addFailure(
        payloadId: Long,
        targetId: Long?,
        noticeId: Long?,
        itemIndex: Int,
        classificationNo: String?,
    ) {
        jdbc.update(
            "INSERT INTO bid_notice_result_source_failures (source_payload_id, item_index, collection_target_id, bid_notice_id, bid_clsfc_no, error_code, error_message, raw_item_json) VALUES (?, ?, ?, ?, ?, 'INVALID_ITEM', 'invalid', '{}'::jsonb)",
            payloadId,
            itemIndex,
            targetId,
            noticeId,
            classificationNo,
        )
    }

    private fun countingReader(queryCount: AtomicInteger): BidNoticeResultCollectionFactsReader {
        val listener =
            object : ExecuteListener {
                override fun executeStart(ctx: ExecuteContext) {
                    queryCount.incrementAndGet()
                }
            }
        return BidNoticeResultCollectionFactsReader(
            DSL.using(dsl.configuration().derive(DefaultExecuteListenerProvider(listener))),
        )
    }

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbc.queryForObject(sql, Long::class.java, *args))

    private data class Fixture(
        val runId: Long,
        val noticeId: Long,
        val wideTargetId: Long,
        val widePayloadId: Long,
    )

    private companion object {
        const val SUMMARY_OPERATION = "GET_OPENG_RESULT_LIST_INFO_CNSTWK"
        const val EXACT_OPERATION = "GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT"
        const val RESERVE_OPERATION = "GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL"
    }
}
