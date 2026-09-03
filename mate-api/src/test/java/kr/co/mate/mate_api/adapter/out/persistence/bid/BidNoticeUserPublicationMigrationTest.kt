package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.OffsetDateTime
import java.util.UUID

/** V102가 검증된 최초 하위 수집 시도만 사용자 공개 checklist와 공개 사실로 이관하는지 검증한다. */
@Testcontainers
class BidNoticeUserPublicationMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        SharedPostgresTestServers.migration.resetMigrationDatabase(101)
    }

    @Test
    fun `V102는 업무 유형별 checklist와 최초 증거 제약 및 공개 조회 index를 만든다`() {
        val constructionId = insertNotice("SCHEMA-CONSTRUCTION", "CONSTRUCTION")
        val goodsId = insertNotice("SCHEMA-GOODS", "GOODS")
        val serviceId = insertNotice("SCHEMA-SERVICE", "SERVICE")
        val evidenceRunId = insertRun("SCHEMA-EVIDENCE")

        migrateToV102()

        assertThat(requirementTypes(constructionId))
            .containsExactlyInAnyOrder("LICENSE_LIMIT", "PARTICIPATION_REGION", "BASE_AMOUNT")
        assertThat(requirementTypes(goodsId))
            .containsExactlyInAnyOrder("LICENSE_LIMIT", "PARTICIPATION_REGION", "PURCHASE_ITEM", "BASE_AMOUNT")
        assertThat(requirementTypes(serviceId))
            .containsExactlyInAnyOrder("LICENSE_LIMIT", "PARTICIPATION_REGION", "PURCHASE_ITEM", "BASE_AMOUNT")
        assertThat(constraintNames("bid_notice_user_publication_requirements"))
            .contains(
                "pk_bn_user_publication_requirement",
                "fk_bn_user_publication_requirement_notice",
                "fk_bn_user_publication_requirement_run",
                "chk_bn_user_publication_requirement_first_evidence",
            )
        assertThat(indexNames("bid_notice_user_publications"))
            .contains("bid_notice_user_publications_pkey")

        assertThatThrownBy {
            jdbcTemplate.update(
                """
                UPDATE bid_notice_user_publication_requirements
                SET first_attempted_at = CURRENT_TIMESTAMP
                WHERE bid_notice_id = ? AND requirement_type = 'BASE_AMOUNT'
                """.trimIndent(),
                constructionId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        assertThatThrownBy {
            jdbcTemplate.update(
                "INSERT INTO bid_notice_user_publication_requirements(bid_notice_id, requirement_type) VALUES (?, 'BASE_AMOUNT')",
                constructionId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        assertThatThrownBy {
            jdbcTemplate.update(
                """
                UPDATE bid_notice_user_publication_requirements
                SET first_attempted_at = CURRENT_TIMESTAMP,
                    first_outcome = 'FAILED',
                    evidence_kind = 'COLLECTION_OPERATION_FAILURE',
                    evidence_collection_run_id = ?
                WHERE bid_notice_id = ? AND requirement_type = 'BASE_AMOUNT'
                """.trimIndent(),
                evidenceRunId,
                constructionId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        val requirementCount = countRows("bid_notice_user_publication_requirements")
        val secondMigration = migrateToV102()
        assertThat(secondMigration.migrationsExecuted).isZero()
        assertThat(countRows("bid_notice_user_publication_requirements")).isEqualTo(requirementCount)
    }

    @Test
    fun `V102는 공고별 terminal 증거의 가장 오래된 시도를 고정하고 마지막 시각에 공개한다`() {
        val constructionId = insertNotice("BF-CONSTRUCTION", "CONSTRUCTION")
        val constructionRunId = insertRun("BACKFILL-CONSTRUCTION")
        insertEnrichmentStatus(constructionId, "LICENSE_LIMIT", "HAS_ROWS", constructionRunId, at(10))
        insertEnrichmentStatus(constructionId, "PARTICIPATION_REGION", "FETCH_FAILED", constructionRunId, at(11))
        val oldBaseRunId = insertDirectBaseAmountNoRows(constructionId, "CONSTRUCTION", "BASE-OLD", at(12))
        insertDirectBaseAmountNoRows(constructionId, "CONSTRUCTION", "BASE-NEW", at(13))

        val serviceId = insertNotice("BF-SERVICE", "SERVICE")
        val serviceRunId = insertRun("BACKFILL-SERVICE")
        insertEnrichmentStatus(serviceId, "LICENSE_LIMIT", "NO_ROWS", serviceRunId, at(9))
        insertEnrichmentStatus(serviceId, "PARTICIPATION_REGION", "UNKNOWN", serviceRunId, at(10))
        val purchaseRunId = insertPurchaseItemFailure(serviceId, "SERVICE", "PURCHASE-FAILED", at(14))
        insertDirectBaseAmountNoRows(serviceId, "SERVICE", "SERVICE-BASE", at(15))

        migrateToV102()

        assertThat(requirement(constructionId, "PARTICIPATION_REGION"))
            .containsEntry("first_outcome", "FAILED")
            .containsEntry("evidence_kind", "ENRICHMENT_STATUS")
        assertThat(requirement(constructionId, "LICENSE_LIMIT"))
            .containsEntry("first_outcome", "HAS_ROWS")
        assertThat(requirement(constructionId, "BASE_AMOUNT"))
            .containsEntry("first_outcome", "NO_ROWS")
            .containsEntry("evidence_kind", "BASE_AMOUNT_TARGET")
            .containsEntry("evidence_collection_run_id", oldBaseRunId)
        assertThat(publicationTime(constructionId)).isEqualTo(at(12).toInstant())

        assertThat(requirement(serviceId, "PARTICIPATION_REGION"))
            .containsEntry("first_outcome", "UNKNOWN")
        assertThat(requirement(serviceId, "PURCHASE_ITEM"))
            .containsEntry("first_outcome", "FAILED")
            .containsEntry("evidence_kind", "PURCHASE_ITEM_TARGET")
            .containsEntry("evidence_collection_run_id", purchaseRunId)
        assertThat(publicationTime(serviceId)).isEqualTo(at(15).toInstant())
    }

    @Test
    fun `V102는 검증된 window와 reconcile target만 인정하고 근거 없는 operation 실패는 공개하지 않는다`() {
        val windowNoticeId = insertNotice("WINDOW-VALID", "CONSTRUCTION")
        val windowEnrichmentRunId = insertRun("WINDOW-VALID-ENRICHMENT")
        insertEnrichmentStatus(windowNoticeId, "LICENSE_LIMIT", "NO_ROWS", windowEnrichmentRunId, at(8))
        insertEnrichmentStatus(windowNoticeId, "PARTICIPATION_REGION", "NO_ROWS", windowEnrichmentRunId, at(9))
        val windowRunId = insertWindowBaseAmountNoRows(windowNoticeId, "CONSTRUCTION", "WINDOW-VALID", at(12))

        val purchaseNoticeId = insertNotice("PURCHASE-VALID", "GOODS")
        val purchaseEnrichmentRunId = insertRun("PURCHASE-VALID-ENRICHMENT")
        insertEnrichmentStatus(purchaseNoticeId, "LICENSE_LIMIT", "HAS_ROWS", purchaseEnrichmentRunId, at(8))
        insertEnrichmentStatus(purchaseNoticeId, "PARTICIPATION_REGION", "NO_ROWS", purchaseEnrichmentRunId, at(9))
        val purchaseRunId = insertReconciledPurchaseItemNoRows(purchaseNoticeId, "GOODS", "PURCHASE-VALID", at(11))
        insertDirectBaseAmountNoRows(purchaseNoticeId, "GOODS", "PURCHASE-BASE", at(10))

        val unreconciledNoticeId = insertNotice("PURCHASE-PENDING", "GOODS")
        insertUnreconciledPurchaseItemSource(unreconciledNoticeId, "GOODS", "PURCHASE-PENDING", at(11))

        val mismatchedFailureNoticeId = insertNotice("PURCHASE-MM-FAIL", "GOODS")
        insertPurchaseItemFailure(mismatchedFailureNoticeId, "SERVICE", "PURCHASE-MISMATCHED-FAILURE", at(11))

        val mismatchedAppliedNoticeId = insertNotice("PURCHASE-MM-APPLY", "GOODS")
        insertReconciledPurchaseItemNoRows(mismatchedAppliedNoticeId, "SERVICE", "PURCHASE-MISMATCHED-APPLIED", at(11))

        val mismatchedRetainedNoticeId = insertNotice("PURCHASE-MM-RETAIN", "GOODS")
        insertRetainedPurchaseItemFailure(mismatchedRetainedNoticeId, "SERVICE", "PURCHASE-MISMATCHED-RETAINED", at(11))

        val statusOnlyNoticeId = insertNotice("STATUS-ONLY", "CONSTRUCTION")
        val statusOnlyRunId = insertRun("STATUS-ONLY")
        insertEnrichmentStatusWithoutTerminalTransition(statusOnlyNoticeId, "LICENSE_LIMIT", "NO_ROWS", statusOnlyRunId, at(8))

        val deletedStatusNoticeId = insertNotice("DELETED-STATUS", "CONSTRUCTION")
        val deletedStatusRunId = insertRun("DELETED-STATUS")
        insertEnrichmentStatus(deletedStatusNoticeId, "LICENSE_LIMIT", "HAS_ROWS", deletedStatusRunId, at(8))
        jdbcTemplate.update(
            "UPDATE bid_notice_enrichment_statuses SET deleted_at = ? WHERE bid_notice_id = ? AND collection_run_id = ?",
            at(13),
            deletedStatusNoticeId,
            deletedStatusRunId,
        )

        val deletedJobNoticeId = insertNotice("DELETED-JOB", "CONSTRUCTION")
        val deletedJobRunId = insertDirectBaseAmountNoRows(deletedJobNoticeId, "CONSTRUCTION", "DELETED-JOB", at(12))
        jdbcTemplate.update(
            "UPDATE nara_source_payload_processing_jobs SET deleted_at = ? WHERE collection_run_id = ?",
            at(13),
            deletedJobRunId,
        )

        val unsupportedNoticeId = insertNotice("GENERIC-FAILED", "CONSTRUCTION")
        val unsupportedEnrichmentRunId = insertRun("GENERIC-FAILED-ENRICHMENT")
        insertEnrichmentStatus(unsupportedNoticeId, "LICENSE_LIMIT", "NO_ROWS", unsupportedEnrichmentRunId, at(8))
        insertEnrichmentStatus(unsupportedNoticeId, "PARTICIPATION_REGION", "NO_ROWS", unsupportedEnrichmentRunId, at(9))
        insertUncheckedBaseAmountState(unsupportedNoticeId)
        insertGenericFailedBaseAmountOperation(unsupportedNoticeId, "GENERIC-FAILED", at(12))

        migrateToV102()

        assertThat(requirement(windowNoticeId, "BASE_AMOUNT"))
            .containsEntry("first_outcome", "NO_ROWS")
            .containsEntry("evidence_kind", "SOURCE_PAYLOAD_JOB")
            .containsEntry("evidence_collection_run_id", windowRunId)
        assertThat(publicationTime(windowNoticeId)).isEqualTo(at(12).toInstant())

        assertThat(requirement(purchaseNoticeId, "PURCHASE_ITEM"))
            .containsEntry("first_outcome", "NO_ROWS")
            .containsEntry("evidence_kind", "PURCHASE_ITEM_TARGET")
            .containsEntry("evidence_collection_run_id", purchaseRunId)
        assertThat(publicationTime(purchaseNoticeId)).isEqualTo(at(11).toInstant())

        assertThat(requirement(unsupportedNoticeId, "BASE_AMOUNT")["first_attempted_at"]).isNull()
        assertThat(publicationExists(unsupportedNoticeId)).isFalse()
        assertThat(requirement(unsupportedNoticeId, "LICENSE_LIMIT")["first_attempted_at"]).isNotNull()
        assertThat(requirement(unsupportedNoticeId, "PARTICIPATION_REGION")["first_attempted_at"]).isNotNull()
        assertThat(requirement(unreconciledNoticeId, "PURCHASE_ITEM")["first_attempted_at"]).isNull()
        assertThat(requirement(mismatchedFailureNoticeId, "PURCHASE_ITEM")["first_attempted_at"]).isNull()
        assertThat(requirement(mismatchedAppliedNoticeId, "PURCHASE_ITEM")["first_attempted_at"]).isNull()
        assertThat(requirement(mismatchedRetainedNoticeId, "PURCHASE_ITEM")["first_attempted_at"]).isNull()
        assertThat(requirement(statusOnlyNoticeId, "LICENSE_LIMIT")["first_attempted_at"]).isNull()
        assertThat(requirement(deletedStatusNoticeId, "LICENSE_LIMIT")["first_attempted_at"]).isNull()
        assertThat(requirement(deletedJobNoticeId, "BASE_AMOUNT")["first_attempted_at"]).isNull()
    }

    private fun insertNotice(
        key: String,
        bidType: String,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notices(bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
                VALUES (?, '00', 'V102 migration test', ?, 'NORMAL')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                key,
                bidType,
            ),
        )

    private fun insertRun(key: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_collection_runs(
                    collection_run_key, collection_mode, window_start, window_end, status, started_at
                ) VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "V102-$key-${UUID.randomUUID()}",
                at(1),
                at(20),
                at(1),
            ),
        )

    private fun insertEnrichmentStatus(
        noticeId: Long,
        type: String,
        status: String,
        runId: Long,
        processedAt: OffsetDateTime,
    ) {
        insertRunNotice(runId, noticeId)
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_operations(
                collection_run_id, operation, status, total_count, fetched_count,
                source_payload_count, started_at, completed_at
            ) VALUES (?, ?, ?, 1, 0, 1, ?, ?)
            ON CONFLICT (collection_run_id, operation) DO NOTHING
            """.trimIndent(),
            runId,
            type,
            if (status in setOf("FETCH_FAILED", "UNKNOWN")) "PARTIALLY_FAILED" else "COMPLETED",
            at(1),
            processedAt,
        )
        insertEnrichmentStatusWithoutTerminalTransition(noticeId, type, status, runId, processedAt)
    }

    private fun insertEnrichmentStatusWithoutTerminalTransition(
        noticeId: Long,
        type: String,
        status: String,
        runId: Long,
        processedAt: OffsetDateTime,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_enrichment_statuses(
                bid_notice_id, enrichment_type, status, collection_run_id, processed_at
            ) VALUES (?, ?, ?, ?, ?)
            """.trimIndent(),
            noticeId,
            type,
            status,
            runId,
            processedAt,
        )
    }

    private fun insertUnreconciledPurchaseItemSource(
        noticeId: Long,
        businessType: String,
        key: String,
        completedAt: OffsetDateTime,
    ): Long {
        val runId = insertRun(key)
        val targetId = insertPurchaseItemTarget(noticeId, businessType, key, runId)
        insertPurchaseItemPayload(targetId, businessType, key, runId, completedAt)
        jdbcTemplate.update(
            """
            UPDATE bid_notice_purchase_item_collection_targets
            SET outcome = 'SOURCE_RECEIVED', resolved_at = ?, apply_result = 'APPLIED', updated_at = ?
            WHERE id = ?
            """.trimIndent(),
            completedAt.minusMinutes(1),
            completedAt,
            targetId,
        )
        return runId
    }

    private fun insertDirectBaseAmountNoRows(
        noticeId: Long,
        businessType: String,
        key: String,
        completedAt: OffsetDateTime,
    ): Long {
        val runId = insertRun(key)
        val jobId = insertBaseAmountJob(runId, businessType, "$key-JOB", "PROCESSED", completedAt)
        val payloadId = insertBaseAmountPayload(jobId, runId, noticeId, businessType, key, "BID_NOTICE", completedAt)
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_collection_run_targets(
                collection_run_id, bid_notice_id, target_type, business_type,
                selected_next_check_at, request_key, source_payload_id
            ) VALUES (?, ?, 'BASE_AMOUNT', ?, ?, ?, ?)
            """.trimIndent(),
            runId,
            noticeId,
            businessType,
            at(1),
            key,
            payloadId,
        )
        return runId
    }

    private fun insertPurchaseItemFailure(
        noticeId: Long,
        businessType: String,
        key: String,
        failedAt: OffsetDateTime,
    ): Long {
        val runId = insertRun(key)
        val targetId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_purchase_item_collection_targets(
                        collection_run_id, bid_notice_id, business_type, direct_request_key
                    ) VALUES (?, ?, ?, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    runId,
                    noticeId,
                    businessType,
                    key,
                ),
            )
        val failureId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_purchase_item_collection_failure_events(
                        target_id, direct_request_key, error_code, error_message, failed_at
                    ) VALUES (?, ?, 'NARA-500', '외부 호출 실패', ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    targetId,
                    key,
                    failedAt,
                ),
            )
        jdbcTemplate.update(
            """
            UPDATE bid_notice_purchase_item_collection_targets
            SET outcome = 'EXTERNAL_FAILED', external_failure_event_id = ?, resolved_at = ?, updated_at = ?
            WHERE id = ?
            """.trimIndent(),
            failureId,
            failedAt,
            failedAt,
            targetId,
        )
        return runId
    }

    private fun insertReconciledPurchaseItemNoRows(
        noticeId: Long,
        businessType: String,
        key: String,
        completedAt: OffsetDateTime,
    ): Long {
        val runId = insertRun(key)
        val targetId = insertPurchaseItemTarget(noticeId, businessType, key, runId)
        insertPurchaseItemPayload(targetId, businessType, key, runId, completedAt)
        jdbcTemplate.update(
            """
            UPDATE bid_notice_purchase_item_collection_targets
            SET outcome = 'SOURCE_RECEIVED', resolved_at = ?, apply_result = 'APPLIED', updated_at = ?
            WHERE id = ?
            """.trimIndent(),
            completedAt.minusMinutes(1),
            completedAt,
            targetId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_purchase_item_section_states(
                bid_notice_id, status, applied_target_id, last_successful_collected_at,
                last_attempted_at, collection_run_id
            ) VALUES (?, 'NO_ROWS', ?, ?, ?, ?)
            """.trimIndent(),
            noticeId,
            targetId,
            completedAt,
            completedAt,
            runId,
        )
        return runId
    }

    private fun insertRetainedPurchaseItemFailure(
        noticeId: Long,
        businessType: String,
        key: String,
        completedAt: OffsetDateTime,
    ): Long {
        val runId = insertRun(key)
        val targetId = insertPurchaseItemTarget(noticeId, businessType, key, runId)
        insertPurchaseItemPayload(targetId, businessType, key, runId, completedAt)
        jdbcTemplate.update(
            """
            UPDATE bid_notice_purchase_item_collection_targets
            SET outcome = 'SOURCE_RECEIVED', resolved_at = ?, apply_result = 'FAILED_RETAINED', updated_at = ?
            WHERE id = ?
            """.trimIndent(),
            completedAt.minusMinutes(1),
            completedAt,
            targetId,
        )
        return runId
    }

    private fun insertPurchaseItemTarget(
        noticeId: Long,
        businessType: String,
        key: String,
        runId: Long,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_purchase_item_collection_targets(
                    collection_run_id, bid_notice_id, business_type, direct_request_key,
                    expected_direct_payload_count
                ) VALUES (?, ?, ?, ?, 1)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                runId,
                noticeId,
                businessType,
                key,
            ),
        )

    private fun insertPurchaseItemPayload(
        targetId: Long,
        businessType: String,
        key: String,
        runId: Long,
        completedAt: OffsetDateTime,
    ) {
        val jobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs(
                        payload_type, request_key, collection_run_id, collection_operation,
                        business_type, query_type, page_no, status, processing_attempt_count,
                        item_count, succeeded_item_count, failed_item_count, excluded_item_count, processed_at
                    ) VALUES ('PURCHASE_ITEM', ?, ?, 'PURCHASE_ITEM', ?, 'BID_NOTICE_NO', 1,
                              'PROCESSED', 1, 0, 0, 0, 0, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "$key-JOB",
                    runId,
                    businessType,
                    completedAt,
                ),
            )
        val payloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_purchase_item_source_payloads(
                        processing_job_id, request_key, source, source_operation, collection_mode,
                        request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                        business_type, query_type, page_no, collection_target_id, target_page_count, item_count
                    ) VALUES (?, ?, 'NARA', 'GET_PRCHS_PROD_INFO', 'INCREMENTAL', '{}'::jsonb, '{}'::jsonb,
                              ?, ?, 'PURCHASE_ITEM', ?, 'BID_NOTICE_NO', 1, ?, 1, 0)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    jobId,
                    "$key-PAYLOAD",
                    completedAt.minusMinutes(1),
                    runId,
                    businessType,
                    targetId,
                ),
            )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_purchase_item_target_payloads(target_id, source_payload_id) VALUES (?, ?)",
            targetId,
            payloadId,
        )
    }

    private fun insertWindowBaseAmountNoRows(
        noticeId: Long,
        businessType: String,
        key: String,
        completedAt: OffsetDateTime,
    ): Long {
        val runId = insertRun(key)
        insertRunNotice(runId, noticeId)
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_operations(
                collection_run_id, operation, status, total_count, fetched_count,
                source_payload_count, started_at, completed_at
            ) VALUES (?, 'BASE_AMOUNT', 'COMPLETED', 0, 0, 1, ?, ?)
            """.trimIndent(),
            runId,
            at(1),
            completedAt,
        )
        val jobId = insertBaseAmountJob(runId, businessType, "$key-JOB", "PROCESSED", completedAt.minusMinutes(1), pageNo = 1)
        insertBaseAmountPayload(jobId, runId, null, businessType, key, "WINDOW", completedAt.minusMinutes(2))
        return runId
    }

    private fun insertGenericFailedBaseAmountOperation(
        noticeId: Long,
        key: String,
        failedAt: OffsetDateTime,
    ) {
        val runId = insertRun(key)
        insertRunNotice(runId, noticeId)
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_operations(
                collection_run_id, operation, status, started_at, completed_at, error_code, error_message
            ) VALUES (?, 'BASE_AMOUNT', 'FAILED', ?, ?, 'GENERIC_FAILURE', '실제 요청 근거 없음')
            """.trimIndent(),
            runId,
            failedAt,
            failedAt,
        )
    }

    private fun insertRunNotice(
        runId: Long,
        noticeId: Long,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_notices(collection_run_id, bid_notice_id, bid_ntce_no, bid_ntce_ord)
            SELECT ?, notice.id, notice.bid_ntce_no, notice.bid_ntce_ord
            FROM bid_notices notice
            WHERE notice.id = ?
              AND NOT EXISTS (
                  SELECT 1
                  FROM nara_collection_run_notices existing
                  WHERE existing.collection_run_id = ?
                    AND existing.bid_notice_id = notice.id
                    AND existing.deleted_at IS NULL
              )
            """.trimIndent(),
            runId,
            noticeId,
            runId,
        )
    }

    private fun insertBaseAmountJob(
        runId: Long,
        businessType: String,
        key: String,
        status: String,
        processedAt: OffsetDateTime,
        pageNo: Int? = null,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_source_payload_processing_jobs(
                    payload_type, request_key, collection_run_id, collection_operation, business_type,
                    page_no, status, processing_attempt_count, item_count, succeeded_item_count,
                    failed_item_count, excluded_item_count, processed_at
                ) VALUES ('BASE_AMOUNT', ?, ?, 'BASE_AMOUNT', ?, ?, ?, 1, 0, 0, 0, 0, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                key,
                runId,
                businessType,
                pageNo,
                status,
                processedAt,
            ),
        )

    private fun insertBaseAmountPayload(
        jobId: Long,
        runId: Long,
        noticeId: Long?,
        businessType: String,
        key: String,
        requestScope: String,
        fetchedAt: OffsetDateTime,
    ): Long {
        val sql: String
        val arguments: Array<Any?>
        if (requestScope == "BID_NOTICE") {
            sql =
                """
                INSERT INTO bid_notice_base_amount_source_payloads(
                    processing_job_id, collection_run_id, collection_operation, source_operation,
                    business_type, request_scope, request_key, request_params, target_bid_notice_id,
                    requested_bid_ntce_no, requested_bid_ntce_ord, item_count, payload_json, fetched_at
                )
                SELECT ?, ?, 'BASE_AMOUNT', 'BASE_AMOUNT', ?, 'BID_NOTICE', ?, '{}'::jsonb, notice.id,
                       notice.bid_ntce_no, notice.bid_ntce_ord, 0, '{}'::jsonb, ?
                FROM bid_notices notice
                WHERE notice.id = ?
                RETURNING id
                """.trimIndent()
            arguments = arrayOf(jobId, runId, businessType, "$key-PAYLOAD", fetchedAt, noticeId)
        } else {
            sql =
                """
                INSERT INTO bid_notice_base_amount_source_payloads(
                    processing_job_id, collection_run_id, collection_operation, source_operation,
                    business_type, request_scope, request_key, request_params, target_bid_notice_id,
                    requested_bid_ntce_no, requested_bid_ntce_ord, item_count, payload_json, fetched_at
                ) VALUES (?, ?, 'BASE_AMOUNT', 'BASE_AMOUNT', ?, 'WINDOW', ?, '{}'::jsonb,
                          NULL, NULL, NULL, 0, '{}'::jsonb, ?)
                RETURNING id
                """.trimIndent()
            arguments = arrayOf(jobId, runId, businessType, "$key-PAYLOAD", fetchedAt)
        }
        return requireNotNull(jdbcTemplate.queryForObject(sql, Long::class.java, *arguments))
    }

    private fun insertUncheckedBaseAmountState(noticeId: Long) {
        jdbcTemplate.update(
            "INSERT INTO bid_notice_base_amount_collection_states(bid_notice_id) VALUES (?)",
            noticeId,
        )
    }

    private fun requirementTypes(noticeId: Long): List<String> =
        jdbcTemplate.queryForList(
            "SELECT requirement_type FROM bid_notice_user_publication_requirements WHERE bid_notice_id = ? ORDER BY requirement_type",
            String::class.java,
            noticeId,
        )

    private fun requirement(
        noticeId: Long,
        type: String,
    ): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            """
            SELECT first_attempted_at, first_outcome, evidence_kind, evidence_collection_run_id
            FROM bid_notice_user_publication_requirements
            WHERE bid_notice_id = ? AND requirement_type = ?
            """.trimIndent(),
            noticeId,
            type,
        )

    private fun publicationTime(noticeId: Long) =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT published_at FROM bid_notice_user_publications WHERE bid_notice_id = ?",
                java.sql.Timestamp::class.java,
                noticeId,
            ),
        ).toInstant()

    private fun publicationExists(noticeId: Long): Boolean =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM bid_notice_user_publications WHERE bid_notice_id = ?)",
                Boolean::class.java,
                noticeId,
            ),
        )

    private fun countRows(tableName: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $tableName", Int::class.java))

    private fun constraintNames(tableName: String): List<String> =
        jdbcTemplate.queryForList(
            "SELECT constraint_name FROM information_schema.table_constraints WHERE table_schema = 'public' AND table_name = ?",
            String::class.java,
            tableName,
        )

    private fun indexNames(tableName: String): List<String> =
        jdbcTemplate.queryForList(
            "SELECT indexname FROM pg_indexes WHERE schemaname = 'public' AND tablename = ?",
            String::class.java,
            tableName,
        )

    private fun migrateToV102() =
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("102"))
            .load()
            .migrate()

    private fun at(hour: Int): OffsetDateTime = OffsetDateTime.parse("2026-09-03T${hour.toString().padStart(2, '0')}:00:00+09:00")

    private companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = SharedPostgresTestServers.migration.container
    }
}
