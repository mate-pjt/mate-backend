package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultReadinessPort
import org.assertj.core.api.Assertions.assertThat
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
class BidNoticeResultReadinessPersistenceAdapterTest {
    @Autowired
    private lateinit var port: BidNoticeResultReadinessPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun `정상 detail whole-set의 target payload observation source state를 함께 집계한다`() {
        val fixture = fixture(expectedPages = 1, jobStatus = "PROCESSED", failedItems = 0)
        insertMarkers(fixture.runId, detailCount = 1, recheckCount = 1)

        val snapshot = port.findSnapshot(fixture.runId)

        assertThat(snapshot.detail.targets.selectedTargetCount).isEqualTo(1)
        assertThat(snapshot.detail.targets.sourcePayloadReceivedTargetCount).isEqualTo(1)
        assertThat(snapshot.detail.payloads.processedPayloadCount).isEqualTo(1)
        assertThat(snapshot.totalPayloads.sourcePayloadCount).isEqualTo(1)
        assertThat(snapshot.itemCount).isEqualTo(3)
        assertThat(snapshot.durableBusinessEvidenceCount).isEqualTo(1)
        assertThat(snapshot.expectedPageInvariantViolationCount).isZero()
    }

    @Test
    fun `부분 처리와 누락 page를 실패 및 page invariant 위반으로 집계한다`() {
        val fixture = fixture(expectedPages = 2, jobStatus = "PARTIALLY_PROCESSED", failedItems = 1)

        val snapshot = port.findSnapshot(fixture.runId)

        assertThat(snapshot.totalPayloads.partiallyProcessedPayloadCount).isEqualTo(1)
        assertThat(snapshot.failedItemCount).isEqualTo(1)
        assertThat(snapshot.failureEvidenceCount).isEqualTo(1)
        assertThat(snapshot.expectedPageInvariantViolationCount).isEqualTo(1)
    }

    @Test
    fun `삭제된 공고의 PENDING target은 NOTICE_DELETED로 보고 0건 marker를 증거로 센다`() {
        val runId = insertRun("DELETED")
        val noticeId = insertNotice("DELETED", deleted = true)
        insertPendingSummaryTarget(runId, noticeId)
        insertMarkers(runId, detailCount = 0, recheckCount = 0)

        val snapshot = port.findSnapshot(runId)

        assertThat(snapshot.summary.targets.pendingTargetCount).isZero()
        assertThat(snapshot.summary.targets.noticeDeletedTargetCount).isEqualTo(1)
        assertThat(snapshot.recheckMarkerSelectedTargetCount).isZero()
        assertThat(snapshot.detailMarkerSelectedTargetCount).isZero()
        assertThat(snapshot.durableBusinessEvidenceCount).isEqualTo(2)
    }

    @Test
    fun `Backfill Window는 세 업무 유형과 첫 page가 계산한 전체 page를 모두 요구한다`() {
        val runId = insertRun("WINDOW-PAGES")
        insertWindowPage(runId, "CONSTRUCTION", "GET_OPENG_RESULT_LIST_INFO_CNSTWK", 1, 100, 150, 100)

        assertThat(port.findSnapshot(runId).expectedPageInvariantViolationCount).isEqualTo(3)

        insertWindowPage(runId, "CONSTRUCTION", "GET_OPENG_RESULT_LIST_INFO_CNSTWK", 2, 100, 150, 50)
        insertWindowPage(runId, "GOODS", "GET_OPENG_RESULT_LIST_INFO_THNG", 1, 100, 0, 0)
        insertWindowPage(runId, "SERVICE", "GET_OPENG_RESULT_LIST_INFO_SERVC", 1, 100, 0, 0)

        assertThat(port.findSnapshot(runId).expectedPageInvariantViolationCount).isZero()
    }

    private fun fixture(
        expectedPages: Int,
        jobStatus: String,
        failedItems: Int,
    ): Fixture {
        val fixtureKey = "R-$expectedPages-${jobStatus.take(4)}"
        val runId = insertRun(fixtureKey)
        val noticeId = insertNotice(fixtureKey)
        val resultId =
            id(
                "INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status) VALUES (?, '1', '001', 'OPENED') RETURNING id",
                noticeId,
            )
        val targetId =
            id(
                """
                INSERT INTO bid_notice_result_collection_targets
                    (collection_run_id, target_stage, source_operation, bid_notice_id, bid_result_id,
                     business_type, direct_request_key, expected_payload_count, outcome, resolved_at)
                VALUES (?, 'DETAIL', ?, ?, ?, 'CONSTRUCTION', ?, ?, 'SOURCE_RECEIVED', ?) RETURNING id
                """.trimIndent(),
                runId,
                OPERATION,
                noticeId,
                resultId,
                "READY-TARGET-$runId",
                expectedPages,
                NOW,
            )
        val jobId =
            id(
                """
                INSERT INTO nara_source_payload_processing_jobs
                    (payload_type, request_key, collection_run_id, collection_operation, page_no, status,
                     item_count, succeeded_item_count, failed_item_count, excluded_item_count)
                VALUES ('BID_RESULT', ?, ?, 'BID_RESULT', 1, ?, 3, ?, ?, 0) RETURNING id
                """.trimIndent(),
                "READY-JOB-$runId",
                runId,
                jobStatus,
                3 - failedItems,
                failedItems,
            )
        val payloadId =
            id(
                """
                INSERT INTO bid_notice_result_source_payloads
                    (processing_job_id, request_key, source, source_operation, request_scope, business_type,
                     request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                     page_no, collection_target_id, target_page_count, item_count)
                VALUES (?, ?, 'NARA', ?, 'BID_NOTICE', 'CONSTRUCTION', '{}'::jsonb, '{}'::jsonb,
                        ?, ?, 'BID_RESULT', 1, ?, ?, 3) RETURNING id
                """.trimIndent(),
                jobId,
                "READY-PAYLOAD-$runId",
                OPERATION,
                NOW,
                runId,
                targetId,
                expectedPages,
            )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_result_source_payload_observations
                (source_payload_id, envelope_status, reported_num_of_rows, reported_total_count,
                 succeeded_item_count, failed_item_count, excluded_item_count, normalized_at)
            VALUES (?, 'HAS_ROWS', 100, 3, ?, ?, 0, ?)
            """.trimIndent(),
            payloadId,
            3 - failedItems,
            failedItems,
            NOW,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_result_source_states
                (bid_result_id, source_operation, observation_status, source_version_at,
                 content_fingerprint, observed_at, last_normal_observed_at, source_payload_id, collection_target_id)
            VALUES (?, ?, 'HAS_ROWS', ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            resultId,
            OPERATION,
            NOW,
            "a".repeat(64),
            NOW,
            NOW,
            payloadId,
            targetId,
        )
        return Fixture(runId)
    }

    private fun insertRun(key: String): Long {
        val runId =
            id(
                "INSERT INTO nara_collection_runs (collection_run_key, collection_mode, window_start, window_end, status) VALUES (?, 'BACKFILL', ?, ?, 'RUNNING') RETURNING id",
                key,
                NOW.minusHours(1),
                NOW,
            )
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status) VALUES (?, 'BID_RESULT', 'PENDING')",
            runId,
        )
        return runId
    }

    private fun insertNotice(
        key: String,
        deleted: Boolean = false,
    ): Long =
        id(
            "INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, deleted_at) VALUES (?, '000', ?, 'CONSTRUCTION', 'NORMAL', ?) RETURNING id",
            key,
            key,
            if (deleted) NOW else null,
        )

    private fun insertPendingSummaryTarget(
        runId: Long,
        noticeId: Long,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_result_collection_targets
                (collection_run_id, target_stage, source_operation, bid_notice_id, business_type,
                 recheck_phase, selected_next_check_at, direct_request_key, outcome)
            VALUES (?, 'SUMMARY', 'GET_OPENG_RESULT_LIST_INFO_CNSTWK', ?, 'CONSTRUCTION',
                    'OPENING_RESULT', ?, ?, 'PENDING')
            """.trimIndent(),
            runId,
            noticeId,
            NOW,
            "DELETED-TARGET-$runId",
        )
    }

    private fun insertMarkers(
        runId: Long,
        detailCount: Int,
        recheckCount: Int,
    ) {
        jdbcTemplate.update(
            "INSERT INTO bid_notice_result_detail_target_snapshots (collection_run_id, collection_operation, finalized_at, selected_target_count) VALUES (?, 'BID_RESULT', ?, ?)",
            runId,
            NOW,
            detailCount,
        )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_result_recheck_run_snapshots (collection_run_id, collection_operation, requested_limit, selected_target_count, selected_recheck_state_count) VALUES (?, 'BID_RESULT', 100, ?, ?)",
            runId,
            recheckCount,
            recheckCount,
        )
    }

    private fun insertWindowPage(
        runId: Long,
        businessType: String,
        operation: String,
        pageNo: Int,
        numOfRows: Int,
        totalCount: Int,
        itemCount: Int,
    ) {
        val key = "WINDOW-$runId-$businessType-$pageNo"
        val jobId =
            id(
                "INSERT INTO nara_source_payload_processing_jobs (payload_type, request_key, collection_run_id, collection_operation, page_no, status, item_count, succeeded_item_count) VALUES ('BID_RESULT', ?, ?, 'BID_RESULT', ?, 'PROCESSED', ?, ?) RETURNING id",
                key,
                runId,
                pageNo,
                itemCount,
                itemCount,
            )
        val payloadId =
            id(
                "INSERT INTO bid_notice_result_source_payloads (processing_job_id, request_key, source, source_operation, request_scope, business_type, request_params, payload_json, fetched_at, collection_run_id, collection_operation, page_no, item_count) VALUES (?, ?, 'NARA', ?, 'WINDOW', ?, '{}'::jsonb, '{}'::jsonb, ?, ?, 'BID_RESULT', ?, ?) RETURNING id",
                jobId,
                key,
                operation,
                businessType,
                NOW,
                runId,
                pageNo,
                itemCount,
            )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_result_source_payload_observations (source_payload_id, envelope_status, reported_num_of_rows, reported_total_count, succeeded_item_count, failed_item_count, excluded_item_count, normalized_at) VALUES (?, ?, ?, ?, ?, 0, 0, ?)",
            payloadId,
            if (totalCount == 0) "NO_ROWS" else "HAS_ROWS",
            numOfRows,
            totalCount,
            itemCount,
            NOW,
        )
    }

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbcTemplate.queryForObject(sql, Long::class.java, *args))

    private data class Fixture(
        val runId: Long,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T00:00:00Z")
        const val OPERATION = "GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT"
    }
}
