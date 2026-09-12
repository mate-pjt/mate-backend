package kr.co.mate.mate_api.application.service.bid.collectionrun

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID

/** 실제 PostgreSQL transaction에서 raw 종료와 사용자 공개 projection의 원자성을 검증한다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class NaraCollectionRunOperationPublicationCoordinatorTransactionTest {
    @MockitoBean
    private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    @Autowired
    private lateinit var coordinator: NaraCollectionRunOperationPublicationCoordinator

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs, bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    fun `coordinator는 기존 transaction 밖에서 raw 종료를 시작하지 않는다`() {
        assertThatThrownBy { coordinator.completeAndProject(completeCommand(1L)) }
            .isInstanceOf(IllegalTransactionStateException::class.java)
    }

    @Test
    fun `projection 실패는 같은 PostgreSQL transaction의 raw 완료도 rollback한다`() {
        val noticeId = insertNotice()
        val runId = insertRun()
        insertCompletedBidNoticeListOperation(runId)
        insertRunningLicenseOperation(runId)
        insertRunNotice(runId, noticeId)
        insertProcessedEmptyLicensePayload(runId)
        insertMalformedChecklist(noticeId)

        assertThatThrownBy {
            transactionTemplate.executeWithoutResult { coordinator.completeAndProject(completeCommand(runId)) }
        }.isInstanceOf(MateException::class.java)
            .hasMessageContaining("공고의 공개 확인 항목이 업무 유형과 맞지 않습니다.")

        assertThat(operationStatus(runId)).isEqualTo("RUNNING")
        assertThat(operationCompletedAt(runId)).isNull()
        assertThat(enrichmentCount(runId, noticeId)).isZero()
        assertThat(requirementAttemptedAt(noticeId)).isNull()
    }

    @Test
    fun `projection 실패는 같은 PostgreSQL transaction의 raw 실패도 rollback한다`() {
        val noticeId = insertNotice()
        val runId = insertRun()
        insertCompletedBidNoticeListOperation(runId)
        insertRunningLicenseOperation(runId)
        insertRunNotice(runId, noticeId)
        insertEnrichment(runId, noticeId)
        insertMalformedChecklist(noticeId)

        assertThatThrownBy {
            transactionTemplate.executeWithoutResult { coordinator.failAndProject(failureCommand(runId)) }
        }.isInstanceOf(MateException::class.java)

        assertThat(operationStatus(runId)).isEqualTo("RUNNING")
        assertThat(operationCompletedAt(runId)).isNull()
        assertThat(requirementAttemptedAt(noticeId)).isNull()
    }

    private fun insertNotice(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notices(bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
                VALUES ('TX-ROLLBACK', '00', 'coordinator transaction test', 'CONSTRUCTION', 'NORMAL')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
            ),
        )

    private fun insertRun(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_collection_runs(
                    collection_run_key, collection_mode, window_start, window_end, status, started_at
                ) VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "coordinator-${UUID.randomUUID()}",
                at(1),
                at(20),
                at(1),
            ),
        )

    private fun insertCompletedBidNoticeListOperation(runId: Long) {
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_operations(
                collection_run_id, operation, status, started_at, completed_at
            ) VALUES (?, 'BID_NOTICE_LIST', 'COMPLETED', ?, ?)
            """.trimIndent(),
            runId,
            at(1),
            at(2),
        )
    }

    private fun insertRunningLicenseOperation(runId: Long) {
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_operations(collection_run_id, operation, status, started_at)
            VALUES (?, 'LICENSE_LIMIT', 'RUNNING', ?)
            """.trimIndent(),
            runId,
            at(2),
        )
    }

    private fun insertRunNotice(
        runId: Long,
        noticeId: Long,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_notices(collection_run_id, bid_notice_id, bid_ntce_no, bid_ntce_ord)
            VALUES (?, ?, 'TX-ROLLBACK', '00')
            """.trimIndent(),
            runId,
            noticeId,
        )
    }

    private fun insertEnrichment(
        runId: Long,
        noticeId: Long,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_enrichment_statuses(
            bid_notice_id, enrichment_type, status, collection_run_id, processed_at
            ) VALUES (?, 'LICENSE_LIMIT', 'FETCH_FAILED', ?, ?)
            """.trimIndent(),
            noticeId,
            runId,
            at(9),
        )
    }

    private fun insertProcessedEmptyLicensePayload(runId: Long) {
        val requestKey = "license-empty-$runId"
        val jobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs(
                        payload_type, request_key, collection_run_id, collection_operation,
                        status, processing_attempt_count, item_count, succeeded_item_count,
                        failed_item_count, excluded_item_count, processed_at
                    ) VALUES ('LICENSE_LIMIT', ?, ?, 'LICENSE_LIMIT', 'PROCESSED', 1, 0, 0, 0, 0, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    requestKey,
                    runId,
                    at(9),
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_source_payloads(
                processing_job_id, source, operation, request_key, request_params, payload_json,
                fetched_at, item_count, collection_run_id, collection_operation, request_scope
            ) VALUES (
                ?, 'NARA', 'getBidPblancListInfoLicenseLimit', ?, CAST('{}' AS jsonb),
                CAST('{}' AS jsonb), ?, 0, ?, 'LICENSE_LIMIT', 'WINDOW'
            )
            """.trimIndent(),
            jobId,
            requestKey,
            at(8),
            runId,
        )
    }

    private fun insertMalformedChecklist(noticeId: Long) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_user_publication_requirements(bid_notice_id, requirement_type)
            VALUES (?, 'LICENSE_LIMIT'), (?, 'PARTICIPATION_REGION')
            """.trimIndent(),
            noticeId,
            noticeId,
        )
    }

    private fun operationStatus(runId: Long): String? =
        jdbcTemplate.queryForObject(
            "SELECT status FROM nara_collection_run_operations WHERE collection_run_id = ? AND operation = 'LICENSE_LIMIT'",
            String::class.java,
            runId,
        )

    private fun operationCompletedAt(runId: Long): OffsetDateTime? =
        jdbcTemplate.queryForObject(
            "SELECT completed_at FROM nara_collection_run_operations WHERE collection_run_id = ? AND operation = 'LICENSE_LIMIT'",
            OffsetDateTime::class.java,
            runId,
        )

    private fun enrichmentCount(
        runId: Long,
        noticeId: Long,
    ): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM bid_notice_enrichment_statuses
                WHERE collection_run_id = ? AND bid_notice_id = ? AND enrichment_type = 'LICENSE_LIMIT'
                """.trimIndent(),
                Int::class.java,
                runId,
                noticeId,
            ),
        )

    private fun requirementAttemptedAt(noticeId: Long): OffsetDateTime? =
        jdbcTemplate.queryForObject(
            """
            SELECT first_attempted_at
            FROM bid_notice_user_publication_requirements
            WHERE bid_notice_id = ? AND requirement_type = 'LICENSE_LIMIT'
            """.trimIndent(),
            OffsetDateTime::class.java,
            noticeId,
        )

    private fun completeCommand(runId: Long) =
        NaraCollectionRunOperationCompleteSaveCommand(
            collectionRunId = runId,
            operation = NaraCollectionRunOperation.LICENSE_LIMIT,
            completedAt = AT,
        )

    private fun failureCommand(runId: Long) =
        NaraCollectionRunOperationFailureSaveCommand(
            collectionRunId = runId,
            operation = NaraCollectionRunOperation.LICENSE_LIMIT,
            errorCode = "TEST_FAILURE",
            errorMessage = "원본 작업 실패",
            failedAt = AT,
        )

    private fun at(hour: Int): OffsetDateTime = OffsetDateTime.parse("2026-09-03T${hour.toString().padStart(2, '0')}:00:00+09:00")

    private companion object {
        val AT: OffsetDateTime = OffsetDateTime.parse("2026-09-03T10:00:00+09:00")
    }
}
