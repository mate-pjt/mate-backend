package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSectionQueryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSectionReadModel
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidNoticeBaseAmountSectionQueryPersistenceAdapterTest {
    @Autowired
    private lateinit var port: BidNoticeBaseAmountSectionQueryPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    @DisplayName("실제 DB에서 active 분류 값·complete pair·최신 자동 실패 facts를 조립한다")
    fun findByBidNoticeId_activeValuesAndLatestAutomaticFailure_assemblesReadModel() {
        val fixture = insertSuccessfulClassificationSnapshot("SECTION-AUTO")
        val failedAt = SNAPSHOT_AT.plusMinutes(5)
        insertAutomaticExternalFailure(fixture.noticeId, "SECTION-AUTO", failedAt)

        val readModel = port.findByBidNoticeId(fixture.noticeId)!!

        assertThat(readModel.bidNoticeId).isEqualTo(fixture.noticeId)
        assertThat(readModel.collectionState.lastCompleteSnapshotAt).isEqualTo(SNAPSHOT_AT)
        assertThat(readModel.collectionState.lastCompleteSourcePayloadId).isEqualTo(fixture.completePayloadId)
        assertThat(readModel.values.map { it.scope }).containsOnly("CLASSIFICATION")
        assertThat(readModel.values.map { it.bidClsfcNo }).containsExactly("2", "10")
        assertThat(readModel.values.map { it.baseAmount }).containsExactly(200L.toBigDecimal(), 1_000L.toBigDecimal())
        assertThat(readModel.values.map { it.bidClsfcNo }).doesNotContain("99")
        assertThat(readModel.collectionFacts.requestExists).isTrue()
        assertThat(readModel.collectionFacts.operationStatus?.name).isEqualTo("FAILED")
        assertThat(readModel.collectionFacts.currentAttemptHasExternalFailure).isTrue()
        assertThat(readModel.collectionFacts.currentAttemptMatchesContent).isFalse()
        assertThat(readModel.collectionFacts.lastAttemptedAt).isEqualTo(failedAt)
        assertThat(readModel.collectionFacts.lastSuccessfulAt).isEqualTo(SNAPSHOT_AT)
        assertThat(readModel.collectionFacts.sourceVersionAt).isNull()
        assertThat(BidNoticeBaseAmountSectionReadModel.Value::class.java.declaredFields.map { it.name })
            .doesNotContain("sourcePayloadId", "sourcePayload")
    }

    @Test
    @DisplayName("실제 DB에서 더 최신인 수동 실패가 자동 시도보다 우선한다")
    fun findByBidNoticeId_latestManualFailure_precedesAutomaticAttemptFacts() {
        val fixture = insertSuccessfulClassificationSnapshot("SECTION-MANUAL")
        val automaticFailedAt = SNAPSHOT_AT.plusMinutes(5)
        val manualFailedAt = SNAPSHOT_AT.plusMinutes(6)
        insertAutomaticExternalFailure(fixture.noticeId, "SECTION-MANUAL-AUTO", automaticFailedAt)
        insertManualExternalFailure(fixture.noticeId, "SECTION-MANUAL", manualFailedAt)

        val facts = port.findByBidNoticeId(fixture.noticeId)!!.collectionFacts

        assertThat(facts.requestExists).isTrue()
        assertThat(facts.operationStatus?.name).isEqualTo("FAILED")
        assertThat(facts.currentAttemptHasExternalFailure).isTrue()
        assertThat(facts.currentAttemptMatchesContent).isFalse()
        assertThat(facts.lastAttemptedAt).isEqualTo(manualFailedAt)
        assertThat(facts.lastAttemptedAt).isAfter(automaticFailedAt)
        assertThat(facts.lastSuccessfulAt).isEqualTo(SNAPSHOT_AT)
        assertThat(facts.sourceJobStatus).isNull()
        assertThat(facts.sourceVersionAt).isNull()
    }

    @Test
    @DisplayName("실제 DB에서 성공 target과 원문 Job의 상관관계를 현재 시도로 반환한다")
    fun findByBidNoticeId_successfulAutomaticTarget_returnsCurrentAttemptFacts() {
        val fixture = insertSuccessfulClassificationSnapshot("SECTION-SUCCESS")
        insertAutomaticSuccess(fixture)

        val facts = port.findByBidNoticeId(fixture.noticeId)!!.collectionFacts

        assertThat(facts.requestExists).isTrue()
        assertThat(facts.operationStatus?.name).isEqualTo("COMPLETED")
        assertThat(facts.sourceJobStatus?.name).isEqualTo("PROCESSED")
        assertThat(facts.currentAttemptHasExternalFailure).isFalse()
        assertThat(facts.currentAttemptMatchesContent).isTrue()
        assertThat(facts.lastAttemptedAt).isEqualTo(SNAPSHOT_AT)
        assertThat(facts.lastSuccessfulAt).isEqualTo(SNAPSHOT_AT)
        assertThat(facts.sourceVersionAt).isEqualTo(SNAPSHOT_AT)
    }

    private fun insertSuccessfulClassificationSnapshot(prefix: String): SnapshotFixture {
        val noticeId = insertNotice(prefix)
        val runId = insertRun("$prefix-SUCCESS-RUN", "COMPLETED")
        insertOperation(runId, "COMPLETED")
        val jobId = insertJob("$prefix-SUCCESS-JOB", runId)
        val completePayloadId = insertPayload(jobId, runId, noticeId, "$prefix-SUCCESS-PAYLOAD", SNAPSHOT_AT)
        jdbcTemplate.update(
            "INSERT INTO bid_notice_base_amount_collection_states " +
                "(bid_notice_id, publication_status, last_complete_snapshot_at, last_complete_source_payload_id, updated_at) " +
                "VALUES (?, 'PUBLISHED', ?, ?, ?)",
            noticeId,
            SNAPSHOT_AT,
            completePayloadId,
            SNAPSHOT_AT,
        )
        insertClassificationValue(noticeId, "2", 200, completePayloadId)
        insertClassificationValue(noticeId, "10", 1_000, completePayloadId)

        val deletedRunId = insertRun("$prefix-DELETED-RUN", "COMPLETED")
        insertOperation(deletedRunId, "COMPLETED")
        val deletedJobId = insertJob("$prefix-DELETED-JOB", deletedRunId)
        val deletedPayloadId =
            insertPayload(
                deletedJobId,
                deletedRunId,
                noticeId,
                "$prefix-DELETED-PAYLOAD",
                SNAPSHOT_AT.plusMinutes(1),
            )
        insertClassificationValue(noticeId, "99", 9_900, deletedPayloadId, deletedAt = SNAPSHOT_AT.plusMinutes(2))
        jdbcTemplate.update(
            "UPDATE bid_notice_base_amount_source_payloads SET deleted_at = ? WHERE id = ?",
            SNAPSHOT_AT.plusMinutes(2),
            deletedPayloadId,
        )
        return SnapshotFixture(
            noticeId = noticeId,
            completeRunId = runId,
            completePayloadId = completePayloadId,
            completeRequestKey = "$prefix-SUCCESS-PAYLOAD",
        )
    }

    private fun insertAutomaticSuccess(fixture: SnapshotFixture) =
        jdbcTemplate.update(
            "INSERT INTO bid_notice_base_amount_collection_run_targets " +
                "(collection_run_id, bid_notice_id, business_type, target_type, selected_next_check_at, request_key, " +
                "source_payload_id, updated_at) VALUES (?, ?, 'GOODS', 'BASE_AMOUNT', ?, ?, ?, ?)",
            fixture.completeRunId,
            fixture.noticeId,
            SNAPSHOT_AT,
            fixture.completeRequestKey,
            fixture.completePayloadId,
            SNAPSHOT_AT,
        )

    private fun insertAutomaticExternalFailure(
        noticeId: Long,
        prefix: String,
        failedAt: OffsetDateTime,
    ) {
        val runId = insertRun("$prefix-FAILED-RUN", "FAILED")
        insertOperation(runId, "FAILED")
        val requestKey = "$prefix-FAILED-REQUEST"
        val failureEventId = insertFailureEvent(runId, noticeId, requestKey, failedAt)
        jdbcTemplate.update(
            "INSERT INTO bid_notice_base_amount_collection_run_targets " +
                "(collection_run_id, bid_notice_id, business_type, target_type, selected_next_check_at, request_key, " +
                "external_failure_event_id, updated_at) VALUES (?, ?, 'GOODS', 'BASE_AMOUNT', ?, ?, ?, ?)",
            runId,
            noticeId,
            failedAt,
            requestKey,
            failureEventId,
            failedAt,
        )
    }

    private fun insertManualExternalFailure(
        noticeId: Long,
        prefix: String,
        failedAt: OffsetDateTime,
    ) {
        val runId = insertRun("$prefix-FAILED-RUN", "FAILED")
        insertOperation(runId, "FAILED")
        jdbcTemplate.update(
            "INSERT INTO bid_notice_base_amount_manual_collection_requests " +
                "(manual_execution_id, idempotency_key, bid_notice_id, business_type, target_type, status, collection_run_id, " +
                "request_key, processing_token, processing_started_at, requested_by_principal, completed_at, " +
                "last_error_code, last_error_message, created_at, updated_at) " +
                "VALUES (?, ?, ?, 'GOODS', 'BASE_AMOUNT', 'FAILED', ?, ?, ?, ?, 'test-operator', ?, " +
                "'TEST_FAILURE', 'test failure', ?, ?)",
            UUID.randomUUID(),
            "$prefix-IDEMPOTENCY",
            noticeId,
            runId,
            "$prefix-REQUEST",
            UUID.randomUUID(),
            failedAt.minusMinutes(1),
            failedAt,
            failedAt.minusMinutes(1),
            failedAt,
        )
    }

    private fun insertNotice(prefix: String): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO bid_notices " +
                "(bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, updated_at) " +
                "VALUES (?, '000', ?, 'GOODS', 'NORMAL', ?) RETURNING id",
            Long::class.java,
            prefix,
            prefix,
            SNAPSHOT_AT,
        )!!

    private fun insertRun(
        key: String,
        status: String,
    ): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO nara_collection_runs " +
                "(collection_run_key, collection_mode, window_start, window_end, status, started_at) " +
                "VALUES (?, 'INCREMENTAL', ?, ?, ?, ?) RETURNING id",
            Long::class.java,
            key,
            SNAPSHOT_AT.minusHours(1),
            SNAPSHOT_AT,
            status,
            SNAPSHOT_AT.minusHours(1),
        )!!

    private fun insertOperation(
        runId: Long,
        status: String,
    ) = jdbcTemplate.update(
        "INSERT INTO nara_collection_run_operations " +
            "(collection_run_id, operation, status, error_code, error_message, updated_at) " +
            "VALUES (?, 'BASE_AMOUNT', ?, CASE WHEN ? = 'FAILED' THEN 'TEST_FAILURE' ELSE NULL END, " +
            "CASE WHEN ? = 'FAILED' THEN 'test failure' ELSE NULL END, ?)",
        runId,
        status,
        status,
        status,
        SNAPSHOT_AT,
    )

    private fun insertJob(
        requestKey: String,
        runId: Long,
    ): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO nara_source_payload_processing_jobs " +
                "(payload_type, request_key, collection_run_id, collection_operation, business_type, status, item_count, " +
                "succeeded_item_count, failed_item_count, excluded_item_count, processing_attempt_count, updated_at) " +
                "VALUES ('BASE_AMOUNT', ?, ?, 'BASE_AMOUNT', 'GOODS', 'PROCESSED', 1, 1, 0, 0, 1, ?) RETURNING id",
            Long::class.java,
            requestKey,
            runId,
            SNAPSHOT_AT,
        )!!

    private fun insertPayload(
        jobId: Long,
        runId: Long,
        noticeId: Long,
        requestKey: String,
        fetchedAt: OffsetDateTime,
    ): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO bid_notice_base_amount_source_payloads " +
                "(processing_job_id, collection_run_id, collection_operation, source_operation, business_type, request_scope, " +
                "request_key, request_params, target_bid_notice_id, requested_bid_ntce_no, requested_bid_ntce_ord, " +
                "payload_json, fetched_at) " +
                "SELECT ?, ?, 'BASE_AMOUNT', 'BASE_AMOUNT', 'GOODS', 'BID_NOTICE', ?, '{}'::jsonb, id, " +
                "bid_ntce_no, bid_ntce_ord, '{}'::jsonb, ? FROM bid_notices WHERE id = ? RETURNING id",
            Long::class.java,
            jobId,
            runId,
            requestKey,
            fetchedAt,
            noticeId,
        )!!

    private fun insertClassificationValue(
        noticeId: Long,
        classificationNo: String,
        baseAmount: Long,
        payloadId: Long,
        deletedAt: OffsetDateTime? = null,
    ) = jdbcTemplate.update(
        "INSERT INTO bid_notice_base_amounts " +
            "(bid_notice_id, scope, bid_classification_no, base_amount, source_input_at, source_payload_id, " +
            "created_at, updated_at, deleted_at) " +
            "VALUES (?, 'CLASSIFICATION', ?, ?, ?, ?, ?, ?, ?)",
        noticeId,
        classificationNo,
        baseAmount,
        SNAPSHOT_AT,
        payloadId,
        SNAPSHOT_AT,
        SNAPSHOT_AT,
        deletedAt,
    )

    private fun insertFailureEvent(
        runId: Long,
        noticeId: Long,
        requestKey: String,
        failedAt: OffsetDateTime,
    ): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO bid_notice_base_amount_collection_failure_events " +
                "(request_key, collection_run_id, bid_notice_id, target_type, failure_source, " +
                "error_code, error_message, failed_at) " +
                "VALUES (?, ?, ?, 'BASE_AMOUNT', 'NARA_CALL', 'TEST_FAILURE', 'test failure', ?) RETURNING id",
            Long::class.java,
            requestKey,
            runId,
            noticeId,
            failedAt,
        )!!

    private data class SnapshotFixture(
        val noticeId: Long,
        val completeRunId: Long,
        val completePayloadId: Long,
        val completeRequestKey: String,
    )

    private companion object {
        val SNAPSHOT_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-18T09:00:00+09:00")
    }
}
