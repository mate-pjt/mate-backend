package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.AdminBidNoticeSourceTraceQueryPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.query.AdminBidNoticeSourceTracePageQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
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
class AdminBidNoticeSourceTracePersistenceAdapterTest {
    @Autowired
    private lateinit var tracePort: AdminBidNoticeSourceTraceQueryPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.update("DELETE FROM bid_notices WHERE bid_ntce_no LIKE 'TRACE-TEST-%'")
    }

    @Test
    @DisplayName("source trace는 공고 연결과 active link를 기준으로 bounded page를 안정 정렬한다")
    fun findPage_ownedActiveTraces_returnsOrderedBoundedMetadata() {
        val noticeId = insertNotice("TRACE-TEST-OWNER")
        val unrelatedNoticeId = insertNotice("TRACE-TEST-OTHER")
        val firstRunId = insertCollectionRun("TRACE-TEST-RUN-OWNER-1")
        val secondRunId = insertCollectionRun("TRACE-TEST-RUN-OWNER-2")
        val deletedRunId = insertCollectionRun("TRACE-TEST-RUN-OWNER-DELETED")
        val unrelatedRunId = insertCollectionRun("TRACE-TEST-RUN-OTHER-1")
        val firstPayloadId =
            insertSourcePayload(
                "TRACE-TEST-REQUEST-OWNER-1",
                firstRunId,
                1,
                "2026-08-14T09:00:00+09:00",
            )
        val secondPayloadId =
            insertSourcePayload(
                "TRACE-TEST-REQUEST-OWNER-2",
                secondRunId,
                2,
                "2026-08-14T09:01:00+09:00",
            )
        val deletedPayloadId =
            insertSourcePayload(
                "TRACE-TEST-REQUEST-OWNER-DELETED",
                deletedRunId,
                3,
                "2026-08-14T09:02:00+09:00",
            )
        insertRunNotice(firstRunId, noticeId, firstPayloadId)
        insertRunNotice(secondRunId, noticeId, secondPayloadId)
        insertRunNotice(deletedRunId, noticeId, deletedPayloadId)
        insertRunNotice(
            unrelatedRunId,
            unrelatedNoticeId,
            insertSourcePayload(
                "TRACE-TEST-REQUEST-OTHER-1",
                unrelatedRunId,
                4,
                "2026-08-14T09:03:00+09:00",
            ),
        )
        jdbcTemplate.update(
            "UPDATE nara_collection_run_notices SET deleted_at = CURRENT_TIMESTAMP WHERE bid_notice_id = ? AND source_payload_id = ?",
            noticeId,
            deletedPayloadId,
        )

        val firstPage = tracePort.findPage(AdminBidNoticeSourceTracePageQuery(noticeId, page = 0, size = 1))
        val secondPage = tracePort.findPage(AdminBidNoticeSourceTracePageQuery(noticeId, page = 1, size = 1))

        assertThat(firstPage.totalElements).isEqualTo(2)
        assertThat(firstPage.items).hasSize(1)
        assertThat(firstPage.items.single().requestKey).isEqualTo("TRACE-TEST-REQUEST-OWNER-2")
        assertThat(firstPage.items.single().itemCount).isEqualTo(3)
        assertThat(firstPage.items.single().succeededItemCount).isEqualTo(2)
        assertThat(firstPage.items.single().failedItemCount).isEqualTo(1)
        assertThat(firstPage.items.single().excludedItemCount).isZero()
        assertThat(secondPage.items.single().requestKey).isEqualTo("TRACE-TEST-REQUEST-OWNER-1")
    }

    @Test
    @DisplayName("source trace는 원문 JSON과 request params를 읽지 않고 승인된 metadata만 반환한다")
    fun findPage_sourcePayloadContainsSensitiveJson_returnsSafeReadModel() {
        val noticeId = insertNotice("TRACE-TEST-SAFE")
        val runId = insertCollectionRun("TRACE-TEST-RUN-SAFE-1")
        val payloadId = insertSourcePayload("TRACE-TEST-REQUEST-SAFE-1", runId, 5, "2026-08-14T09:03:00+09:00")
        insertRunNotice(runId, noticeId, payloadId)

        val item = tracePort.findPage(AdminBidNoticeSourceTracePageQuery(noticeId, 0, 20)).items.single()

        assertThat(item.requestKey).isEqualTo("TRACE-TEST-REQUEST-SAFE-1")
        assertThat(item.sourcePayloadId).isEqualTo(payloadId)
        assertThat(item.sourceEndpoint).isEqualTo("GET_BID_PBLANC_LIST_INFO")
    }

    @Test
    @DisplayName("source trace는 원문과 Job의 Collection Run이 다르면 C006으로 거부한다")
    fun findPage_payloadAndJobRunMismatch_throwsInternalError() {
        val noticeId = insertNotice("TRACE-RUN-MISMATCH")
        val jobRunId = insertCollectionRun("TRACE-TEST-RUN-MISMATCH-JOB")
        val payloadRunId = insertCollectionRun("TRACE-TEST-RUN-MISMATCH-PAYLOAD")
        val payloadId = insertSourcePayload("TRACE-TEST-RUN-MISMATCH", jobRunId, 1, "2026-08-14T09:04:00+09:00")
        insertRunNotice(jobRunId, noticeId, payloadId)
        jdbcTemplate.update("UPDATE bid_notice_source_payloads SET collection_run_id = ? WHERE id = ?", payloadRunId, payloadId)

        assertThatThrownBy { tracePort.findPage(AdminBidNoticeSourceTracePageQuery(noticeId, 0, 20)) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
    }

    @Test
    @DisplayName("source trace는 원문과 Job의 operation이 다르면 C006으로 거부한다")
    fun findPage_payloadAndJobOperationMismatch_throwsInternalError() {
        val noticeId = insertNotice("TRACE-OP-MISMATCH")
        val runId = insertCollectionRun("TRACE-TEST-OPERATION-MISMATCH-RUN")
        val payloadId = insertSourcePayload("TRACE-TEST-OPERATION-MISMATCH", runId, 1, "2026-08-14T09:05:00+09:00")
        insertRunNotice(runId, noticeId, payloadId)
        jdbcTemplate.update(
            "UPDATE bid_notice_source_payloads SET collection_operation = 'LICENSE_LIMIT' WHERE id = ?",
            payloadId,
        )

        assertThatThrownBy { tracePort.findPage(AdminBidNoticeSourceTracePageQuery(noticeId, 0, 20)) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
    }

    @ParameterizedTest(name = "{0} actual branch")
    @EnumSource(NaraCollectionRunOperation::class)
    @DisplayName("각 source trace operation은 실제 PostgreSQL 공고 소유 관계만 반환한다")
    fun findPage_eachActualOperation_returnsOnlyOwnedTrace(operation: NaraCollectionRunOperation) {
        val noticeId = insertNotice("TRACE-TEST-A-${operation.ordinal}")
        val unrelatedNoticeId = insertNotice("TRACE-TEST-U-${operation.ordinal}")
        val fixture = insertOperationTrace(operation, noticeId, "OWNED")
        insertOperationTrace(operation, unrelatedNoticeId, "UNRELATED")

        val page = tracePort.findPage(AdminBidNoticeSourceTracePageQuery(noticeId, 0, 20))

        assertThat(page.totalElements).isEqualTo(1)
        assertThat(page.items.single().operation).isEqualTo(operation)
        assertThat(page.items.single().sourcePayloadId).isEqualTo(fixture.payloadId)
        assertThat(page.items.single().collectionRunId).isEqualTo(fixture.runId)
    }

    @ParameterizedTest(name = "{0} soft delete")
    @EnumSource(NaraCollectionRunOperation::class)
    @DisplayName("각 source trace operation은 soft-delete된 원문과 Job을 제외한다")
    fun findPage_eachActualOperation_excludesSoftDeletedPayloadAndJob(operation: NaraCollectionRunOperation) {
        val noticeId = insertNotice("TRACE-TEST-D-${operation.ordinal}")
        val deletedPayload = insertOperationTrace(operation, noticeId, "DELETED-PAYLOAD")
        val deletedJob = insertOperationTrace(operation, noticeId, "DELETED-JOB")
        softDeletePayload(operation, deletedPayload.payloadId)
        jdbcTemplate.update(
            "UPDATE nara_source_payload_processing_jobs SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?",
            deletedJob.jobId,
        )

        assertThat(tracePort.findPage(AdminBidNoticeSourceTracePageQuery(noticeId, 0, 20)).items).isEmpty()
    }

    @ParameterizedTest(name = "{0} run mismatch")
    @EnumSource(NaraCollectionRunOperation::class)
    @DisplayName("각 source trace operation은 실제 원문과 Job의 Run 불일치를 C006으로 거부한다")
    fun findPage_eachActualOperationWithRunMismatch_throwsInternalError(operation: NaraCollectionRunOperation) {
        val noticeId = insertNotice("TRACE-TEST-R-${operation.ordinal}")
        val fixture = insertOperationTrace(operation, noticeId, "RUN-MISMATCH")
        val mismatchedRunId = insertCollectionRun("TRACE-TEST-OTHER-RUN-${operation.name}")
        jdbcTemplate.update(
            "UPDATE nara_source_payload_processing_jobs SET collection_run_id = ? WHERE id = ?",
            mismatchedRunId,
            fixture.jobId,
        )

        assertInternalTraceError(noticeId)
    }

    @ParameterizedTest(name = "{0} operation mismatch")
    @EnumSource(NaraCollectionRunOperation::class)
    @DisplayName("각 source trace operation은 실제 원문과 Job의 operation 불일치를 C006으로 거부한다")
    fun findPage_eachActualOperationWithOperationMismatch_throwsInternalError(operation: NaraCollectionRunOperation) {
        val noticeId = insertNotice("TRACE-TEST-O-${operation.ordinal}")
        if (operation == NaraCollectionRunOperation.PURCHASE_ITEM || operation == NaraCollectionRunOperation.BID_RESULT) {
            // Job INSERT가 지연 trigger event를 만들기 전에 불일치 fixture용 제약을 해제한다.
            jdbcTemplate.execute(
                "ALTER TABLE nara_source_payload_processing_jobs " +
                    "DROP CONSTRAINT chk_nara_source_payload_jobs_payload_operation_pair",
            )
        }
        val fixture = insertOperationTrace(operation, noticeId, "OP-MISMATCH")
        jdbcTemplate.update(
            "UPDATE nara_source_payload_processing_jobs SET collection_operation = ? WHERE id = ?",
            differentOperation(operation).name,
            fixture.jobId,
        )

        assertInternalTraceError(noticeId)
    }

    private fun differentOperation(operation: NaraCollectionRunOperation): NaraCollectionRunOperation =
        NaraCollectionRunOperation.entries.first { it != operation }

    private fun assertInternalTraceError(noticeId: Long) {
        assertThatThrownBy { tracePort.findPage(AdminBidNoticeSourceTracePageQuery(noticeId, 0, 20)) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
    }

    private fun insertOperationTrace(
        operation: NaraCollectionRunOperation,
        noticeId: Long,
        suffix: String,
    ): TraceFixture {
        val key = "TRACE-TEST-${operation.name}-$suffix-$noticeId"
        val runId = insertCollectionRun("$key-RUN")
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status) VALUES (?, ?, 'PENDING')",
            runId,
            operation.name,
        )
        val jobId = insertOperationJob(operation, noticeId, runId, "$key-JOB")
        val payloadId =
            when (operation) {
                NaraCollectionRunOperation.BID_NOTICE_LIST -> insertBidNoticeListTrace(noticeId, runId, jobId, key)
                NaraCollectionRunOperation.LICENSE_LIMIT -> insertLicenseLimitTrace(noticeId, runId, jobId, key)
                NaraCollectionRunOperation.PARTICIPATION_REGION ->
                    insertParticipationRegionTrace(noticeId, runId, jobId, key)
                NaraCollectionRunOperation.BASE_AMOUNT -> insertBaseAmountTrace(noticeId, runId, jobId, key)
                NaraCollectionRunOperation.PURCHASE_ITEM -> insertPurchaseItemTrace(noticeId, runId, jobId, key)
                NaraCollectionRunOperation.BID_RESULT -> insertBidResultTrace(noticeId, runId, jobId, key)
            }
        return TraceFixture(runId, jobId, payloadId)
    }

    private fun insertOperationJob(
        operation: NaraCollectionRunOperation,
        noticeId: Long,
        runId: Long,
        requestKey: String,
    ): Long {
        val businessType =
            when (operation) {
                NaraCollectionRunOperation.BID_NOTICE_LIST -> "GOODS"
                NaraCollectionRunOperation.PURCHASE_ITEM -> "GOODS"
                NaraCollectionRunOperation.BASE_AMOUNT ->
                    jdbcTemplate.queryForObject(
                        "SELECT bid_type FROM bid_notices WHERE id = ?",
                        String::class.java,
                        noticeId,
                    )
                else -> null
            }
        val queryType =
            when (operation) {
                NaraCollectionRunOperation.BID_NOTICE_LIST -> "REGISTERED_AT"
                NaraCollectionRunOperation.PURCHASE_ITEM -> "BID_NOTICE_NO"
                else -> null
            }
        val pageNo =
            when (operation) {
                NaraCollectionRunOperation.BID_NOTICE_LIST,
                NaraCollectionRunOperation.PURCHASE_ITEM,
                NaraCollectionRunOperation.BID_RESULT,
                -> 1
                else -> null
            }
        return jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_source_payload_processing_jobs (
                payload_type, request_key, collection_run_id, collection_operation, page_no,
                status, business_type, query_type, item_count, succeeded_item_count,
                failed_item_count, excluded_item_count, processing_attempt_count
            ) VALUES (?, ?, ?, ?, ?, 'PROCESSED', ?, ?, 1, 1, 0, 0, 1)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            operation.name,
            requestKey,
            runId,
            operation.name,
            pageNo,
            businessType,
            queryType,
        ) ?: error("job id missing")
    }

    private fun insertBidNoticeListTrace(
        noticeId: Long,
        runId: Long,
        jobId: Long,
        key: String,
    ): Long {
        val payloadId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_source_payloads (
                    processing_job_id, source, operation, collection_mode, request_key,
                    request_params, payload_json, fetched_at, item_count, collection_run_id, collection_operation
                ) VALUES (?, 'NARA', 'GET_BID_PBLANC_LIST_INFO', 'INCREMENTAL', ?,
                          '{}'::jsonb, '{}'::jsonb, ?, 1, ?, 'BID_NOTICE_LIST')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                jobId,
                "$key-PAYLOAD",
                NOW,
                runId,
            ) ?: error("payload id missing")
        insertRunNotice(runId, noticeId, payloadId)
        return payloadId
    }

    private fun insertLicenseLimitTrace(
        noticeId: Long,
        runId: Long,
        jobId: Long,
        key: String,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_license_limit_source_payloads (
                processing_job_id, source, operation, request_key, request_params, payload_json,
                fetched_at, item_count, collection_run_id, collection_operation, request_scope,
                raw_bid_ntce_no, raw_bid_ntce_ord
            ) SELECT ?, 'NARA', 'GET_BID_PBLANC_LIST_INFO_LICENSE_LIMIT', ?, '{}'::jsonb, '{}'::jsonb,
                     ?, 1, ?, 'LICENSE_LIMIT', 'BID_NOTICE', bid_ntce_no, bid_ntce_ord
                FROM bid_notices WHERE id = ?
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            jobId,
            "$key-PAYLOAD",
            NOW,
            runId,
            noticeId,
        ) ?: error("license payload id missing")

    private fun insertParticipationRegionTrace(
        noticeId: Long,
        runId: Long,
        jobId: Long,
        key: String,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_participation_region_source_payloads (
                processing_job_id, source, operation, request_key, request_params, payload_json,
                fetched_at, item_count, collection_run_id, collection_operation, request_scope,
                raw_bid_ntce_no, raw_bid_ntce_ord
            ) SELECT ?, 'NARA', 'GET_BID_PBLANC_LIST_INFO_PARTICIPATION_REGION', ?, '{}'::jsonb, '{}'::jsonb,
                     ?, 1, ?, 'PARTICIPATION_REGION', 'BID_NOTICE', bid_ntce_no, bid_ntce_ord
                FROM bid_notices WHERE id = ?
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            jobId,
            "$key-PAYLOAD",
            NOW,
            runId,
            noticeId,
        ) ?: error("participation payload id missing")

    private fun insertBaseAmountTrace(
        noticeId: Long,
        runId: Long,
        jobId: Long,
        key: String,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_base_amount_source_payloads (
                processing_job_id, collection_run_id, collection_operation, source_operation,
                business_type, request_scope, request_key, request_params, target_bid_notice_id,
                requested_bid_ntce_no, requested_bid_ntce_ord, item_count, payload_json, fetched_at
            ) SELECT ?, ?, 'BASE_AMOUNT', 'BASE_AMOUNT', bid_type, 'BID_NOTICE', ?, '{}'::jsonb, id,
                     bid_ntce_no, bid_ntce_ord, 1, '{}'::jsonb, ?
                FROM bid_notices WHERE id = ?
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            jobId,
            runId,
            "$key-PAYLOAD",
            NOW,
            noticeId,
        ) ?: error("base amount payload id missing")

    private fun insertPurchaseItemTrace(
        noticeId: Long,
        runId: Long,
        jobId: Long,
        key: String,
    ): Long {
        val targetId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_purchase_item_collection_targets (
                    collection_run_id, bid_notice_id, business_type, direct_request_key,
                    outcome, resolved_at, apply_result
                ) VALUES (?, ?, 'GOODS', ?, 'SOURCE_RECEIVED', ?, 'APPLIED')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                runId,
                noticeId,
                "$key-TARGET",
                NOW,
            ) ?: error("purchase target id missing")
        val payloadId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_purchase_item_source_payloads (
                    processing_job_id, request_key, source, source_operation, collection_mode,
                    request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                    business_type, query_type, page_no, collection_target_id, target_page_count, item_count
                ) VALUES (?, ?, 'NARA', 'GET_PRCHS_PROD_INFO', 'INCREMENTAL', '{}'::jsonb, '{}'::jsonb,
                          ?, ?, 'PURCHASE_ITEM', 'GOODS', 'BID_NOTICE_NO', 1, ?, 1, 1)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                jobId,
                "$key-PAYLOAD",
                NOW,
                runId,
                targetId,
            ) ?: error("purchase payload id missing")
        jdbcTemplate.update(
            "INSERT INTO bid_notice_purchase_item_target_payloads (target_id, source_payload_id) VALUES (?, ?)",
            targetId,
            payloadId,
        )
        return payloadId
    }

    private fun insertBidResultTrace(
        noticeId: Long,
        runId: Long,
        jobId: Long,
        key: String,
    ): Long {
        val targetId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_result_collection_targets (
                    collection_run_id, target_stage, source_operation, bid_notice_id, business_type,
                    direct_request_key, expected_payload_count, outcome, resolved_at,
                    recheck_phase, selected_next_check_at
                ) VALUES (?, 'SUMMARY', 'GET_OPENG_RESULT_LIST_INFO_THNG', ?, 'GOODS', ?, 1,
                          'SOURCE_RECEIVED', ?, 'OPENING_RESULT', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                runId,
                noticeId,
                "$key-TARGET",
                NOW,
                NOW,
            ) ?: error("result target id missing")
        return jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_result_source_payloads (
                processing_job_id, request_key, source, source_operation, request_scope, business_type,
                request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                page_no, collection_target_id, target_page_count, item_count
            ) VALUES (?, ?, 'NARA', 'GET_OPENG_RESULT_LIST_INFO_THNG', 'BID_NOTICE', 'GOODS',
                      '{}'::jsonb, '{}'::jsonb, ?, ?, 'BID_RESULT', 1, ?, 1, 1)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            jobId,
            "$key-PAYLOAD",
            NOW,
            runId,
            targetId,
        ) ?: error("result payload id missing")
    }

    private fun softDeletePayload(
        operation: NaraCollectionRunOperation,
        payloadId: Long,
    ) {
        val table =
            when (operation) {
                NaraCollectionRunOperation.BID_NOTICE_LIST -> "bid_notice_source_payloads"
                NaraCollectionRunOperation.LICENSE_LIMIT -> "bid_notice_license_limit_source_payloads"
                NaraCollectionRunOperation.PARTICIPATION_REGION -> "bid_notice_participation_region_source_payloads"
                NaraCollectionRunOperation.BASE_AMOUNT -> "bid_notice_base_amount_source_payloads"
                NaraCollectionRunOperation.PURCHASE_ITEM -> "bid_notice_purchase_item_source_payloads"
                NaraCollectionRunOperation.BID_RESULT -> "bid_notice_result_source_payloads"
            }
        jdbcTemplate.update("UPDATE $table SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", payloadId)
    }

    private fun insertNotice(noticeNo: String): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status) VALUES (?, '000', ?, 'GOODS', 'NORMAL') RETURNING id",
            Long::class.java,
            noticeNo,
            noticeNo,
        ) ?: error("notice id missing")

    private fun insertCollectionRun(runKey: String): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_collection_runs (collection_run_key, collection_mode, window_start, window_end, status, started_at)
            VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING', ?) RETURNING id
            """.trimIndent(),
            Long::class.java,
            runKey,
            NOW,
            NOW.plusMinutes(29),
            NOW,
        ) ?: error("run id missing")

    private fun insertSourcePayload(
        requestKey: String,
        runId: Long,
        pageNo: Int,
        fetchedAt: String,
    ): Long {
        val jobId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_source_payload_processing_jobs (
                    payload_type, request_key, collection_run_id, collection_operation, page_no, status,
                    business_type, query_type, item_count, succeeded_item_count, failed_item_count, excluded_item_count, processing_attempt_count
                ) VALUES ('BID_NOTICE_LIST', ?, ?, 'BID_NOTICE_LIST', ?, 'PARTIALLY_PROCESSED', 'GOODS', 'REGISTERED_AT', 3, 2, 1, 0, 1)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                requestKey,
                runId,
                pageNo,
            ) ?: error("job id missing")
        return jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_source_payloads (
                processing_job_id, source, operation, collection_mode, request_key,
                request_params, payload_json, fetched_at, item_count, collection_run_id, collection_operation
            ) VALUES (?, 'NARA', 'GET_BID_PBLANC_LIST_INFO', 'INCREMENTAL', ?,
                CAST(? AS jsonb), CAST(? AS jsonb), ?, 3, ?, 'BID_NOTICE_LIST') RETURNING id
            """.trimIndent(),
            Long::class.java,
            jobId,
            requestKey,
            "{\"serviceKey\":\"secret\",\"pageNo\":1}",
            "{\"response\":{\"body\":{\"items\":{\"item\":[]}}}}",
            OffsetDateTime.parse(fetchedAt),
            runId,
        ) ?: error("payload id missing")
    }

    private fun insertRunNotice(
        runId: Long,
        noticeId: Long,
        payloadId: Long,
    ) {
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_notices (collection_run_id, bid_notice_id, bid_ntce_no, bid_ntce_ord, source_payload_id) SELECT ?, id, bid_ntce_no, bid_ntce_ord, ? FROM bid_notices WHERE id = ?",
            runId,
            payloadId,
            noticeId,
        )
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-14T09:00:00+09:00")
    }

    private data class TraceFixture(
        val runId: Long,
        val jobId: Long,
        val payloadId: Long,
    )
}
