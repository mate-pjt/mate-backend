package kr.co.mate.mate_api.adapter.out.persistence.nara

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.time.OffsetDateTime
import java.util.UUID

/**
 * 기존 참가가능지역 원문 JSON이 공통 처리 Job으로 안전하게 이관되는지 실제 Flyway 순서로 검증한다.
 */
@Testcontainers
class NaraSourcePayloadProcessingJobMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate =
            JdbcTemplate(
                DriverManagerDataSource(
                    postgres.jdbcUrl,
                    postgres.username,
                    postgres.password,
                ),
            )
        cleanDatabase()
        migrateToVersion15()
    }

    @Test
    @DisplayName("기존 참가가능지역 원문은 처리 상태와 범위 제외 건수를 가진 Job으로 이관된다")
    fun migrate_existingParticipationRegionPayload_backfillsProcessingJob() {
        val collectionRunId = insertCollectionRun()
        val sourcePayloadId = insertLegacyPayload(collectionRunId)

        migrateLatest()

        val row =
            jdbcTemplate.queryForMap(
                """
                SELECT
                    job.payload_type,
                    job.request_key,
                    job.collection_run_id,
                    job.collection_operation,
                    job.page_no,
                    job.status,
                    job.processing_attempt_count,
                    job.item_count,
                    job.succeeded_item_count,
                    job.failed_item_count,
                    job.excluded_item_count,
                    payload.processing_job_id
                FROM bid_notice_participation_region_source_payloads payload
                JOIN nara_source_payload_processing_jobs job
                  ON job.id = payload.processing_job_id
                WHERE payload.id = ?
                """.trimIndent(),
                sourcePayloadId,
            )

        assertThat(row["payload_type"]).isEqualTo("PARTICIPATION_REGION")
        assertThat(row["request_key"]).isEqualTo(REQUEST_KEY)
        assertThat(row["collection_run_id"]).isEqualTo(collectionRunId)
        assertThat(row["collection_operation"]).isEqualTo("PARTICIPATION_REGION")
        assertThat(row["page_no"]).isEqualTo(1)
        assertThat(row["status"]).isEqualTo("PROCESSED")
        assertThat(row["processing_attempt_count"]).isEqualTo(1)
        assertThat(row["item_count"]).isEqualTo(100)
        assertThat(row["succeeded_item_count"]).isEqualTo(20)
        assertThat(row["failed_item_count"]).isEqualTo(0)
        assertThat(row["excluded_item_count"]).isEqualTo(80)
        assertThat(row["processing_job_id"]).isNotNull()
        assertThat(rowCount("nara_source_payload_processing_jobs")).isEqualTo(1)
        assertThat(columnNames("bid_notice_participation_region_source_payloads"))
            .doesNotContain("status", "processed_at", "succeeded_item_count", "failed_item_count", "error_message")
            .contains("item_count", "request_params", "payload_json", "fetched_at")
    }

    @Test
    @DisplayName("Job의 작업권과 재시도 제약 및 복구용 partial index가 생성된다")
    fun migrate_processingJobSchema_enforcesOwnershipAndRecoveryIndexes() {
        migrateLatest()

        assertThat(indexNames())
            .contains(
                "idx_nara_source_payload_jobs_received",
                "idx_nara_source_payload_jobs_retry_wait",
                "idx_nara_source_payload_jobs_processing",
                "idx_nara_source_payload_jobs_run_operation_status",
                "uq_nara_source_payload_jobs_bid_notice_page",
                "uq_nara_source_payload_jobs_other_page",
            )

        assertThatThrownBy {
            insertProcessingJob(
                requestKey = "invalid-processing-owner",
                status = "PROCESSING",
                processingToken = null,
                processingStartedAt = null,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        assertThatThrownBy {
            insertProcessingJob(
                requestKey = "invalid-retry-time",
                status = "RETRY_WAIT",
                nextRetryAt = null,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        assertThatThrownBy {
            insertProcessingJob(
                requestKey = "invalid-terminal-counts",
                status = "PROCESSED",
                itemCount = 1,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        val linkedJobId = insertProcessingJob(requestKey = "linked-job", status = "RECEIVED")
        insertCurrentPayload(requestKey = "linked-job", processingJobId = linkedJobId)
        assertThatThrownBy {
            insertCurrentPayload(requestKey = "linked-job-duplicate", processingJobId = linkedJobId)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            insertCurrentPayloadWithoutJob(requestKey = "missing-job")
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        val invalidWindowJobId = insertProcessingJob(requestKey = "invalid-window-page", status = "RECEIVED")
        assertThatThrownBy {
            insertCurrentPayload(
                requestKey = "invalid-window-page",
                processingJobId = invalidWindowJobId,
                requestScope = "WINDOW",
                requestParams = "{}",
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        val collectionRunId = insertCollectionRun()
        insertProcessingJob(
            requestKey = "run-page-1-first",
            status = "RECEIVED",
            collectionRunId = collectionRunId,
            collectionOperation = "PARTICIPATION_REGION",
            pageNo = 1,
        )
        assertThatThrownBy {
            insertProcessingJob(
                requestKey = "run-page-1-second",
                status = "RECEIVED",
                collectionRunId = collectionRunId,
                collectionOperation = "PARTICIPATION_REGION",
                pageNo = 1,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun cleanDatabase() {
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations(MIGRATION_LOCATION)
            .cleanDisabled(false)
            .load()
            .clean()
    }

    private fun migrateToVersion15() {
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations(MIGRATION_LOCATION)
            .target(MigrationVersion.fromVersion("15"))
            .load()
            .migrate()
    }

    private fun migrateLatest() {
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations(MIGRATION_LOCATION)
            .load()
            .migrate()
    }

    private fun insertCollectionRun(): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_collection_runs (
                collection_run_key,
                collection_mode,
                window_start,
                window_end,
                status,
                started_at
            ) VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING', ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "migration-test-run",
            OffsetDateTime.parse("2026-07-12T10:00:00+09:00"),
            OffsetDateTime.parse("2026-07-12T10:29:59+09:00"),
            OffsetDateTime.parse("2026-07-12T10:00:00+09:00"),
        ) ?: error("migration 검증용 수집 실행을 저장할 수 없습니다.")

    private fun insertLegacyPayload(collectionRunId: Long): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_participation_region_source_payloads (
                source,
                operation,
                request_key,
                request_params,
                payload_json,
                fetched_at,
                processed_at,
                status,
                item_count,
                succeeded_item_count,
                failed_item_count,
                collection_run_id,
                collection_operation,
                request_scope
            ) VALUES (
                'NARA',
                'getBidPblancListInfoPrtcptPsblRgn',
                ?,
                CAST('{"pageNo":1,"numOfRows":100}' AS jsonb),
                CAST('{"response":{}}' AS jsonb),
                ?,
                ?,
                'PROCESSED',
                100,
                20,
                0,
                ?,
                'PARTICIPATION_REGION',
                'WINDOW'
            )
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            REQUEST_KEY,
            OffsetDateTime.parse("2026-07-12T10:05:00+09:00"),
            OffsetDateTime.parse("2026-07-12T10:05:30+09:00"),
            collectionRunId,
        ) ?: error("migration 검증용 참가가능지역 원문을 저장할 수 없습니다.")

    private fun insertProcessingJob(
        requestKey: String,
        status: String,
        processingToken: UUID? = null,
        processingStartedAt: OffsetDateTime? = null,
        nextRetryAt: OffsetDateTime? = null,
        collectionRunId: Long? = null,
        collectionOperation: String? = null,
        pageNo: Int? = null,
        itemCount: Int = 0,
        succeededItemCount: Int = 0,
        failedItemCount: Int = 0,
        excludedItemCount: Int = 0,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_source_payload_processing_jobs (
                payload_type,
                request_key,
                collection_run_id,
                collection_operation,
                page_no,
                status,
                processing_token,
                processing_started_at,
                next_retry_at,
                item_count,
                succeeded_item_count,
                failed_item_count,
                excluded_item_count
            ) VALUES ('PARTICIPATION_REGION', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            requestKey,
            collectionRunId,
            collectionOperation,
            pageNo,
            status,
            processingToken,
            processingStartedAt,
            nextRetryAt,
            itemCount,
            succeededItemCount,
            failedItemCount,
            excludedItemCount,
        ) ?: error("migration 검증용 원문 처리 Job을 저장할 수 없습니다.")

    private fun insertCurrentPayload(
        requestKey: String,
        processingJobId: Long,
        requestScope: String = "BID_NOTICE",
        requestParams: String = "{}",
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_participation_region_source_payloads (
                source,
                operation,
                request_key,
                request_params,
                payload_json,
                fetched_at,
                item_count,
                request_scope,
                processing_job_id
            ) VALUES (
                'NARA',
                'getBidPblancListInfoPrtcptPsblRgn',
                ?,
                CAST(? AS jsonb),
                CAST('{}' AS jsonb),
                ?,
                0,
                ?,
                ?
            )
            """.trimIndent(),
            requestKey,
            requestParams,
            OffsetDateTime.parse("2026-07-12T10:10:00+09:00"),
            requestScope,
            processingJobId,
        )
    }

    private fun insertCurrentPayloadWithoutJob(requestKey: String) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_participation_region_source_payloads (
                source,
                operation,
                request_key,
                request_params,
                payload_json,
                fetched_at,
                item_count,
                request_scope
            ) VALUES (
                'NARA',
                'getBidPblancListInfoPrtcptPsblRgn',
                ?,
                CAST('{}' AS jsonb),
                CAST('{}' AS jsonb),
                ?,
                0,
                'BID_NOTICE'
            )
            """.trimIndent(),
            requestKey,
            OffsetDateTime.parse("2026-07-12T10:10:00+09:00"),
        )
    }

    private fun indexNames(): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT indexname
            FROM pg_indexes
            WHERE tablename = 'nara_source_payload_processing_jobs'
            """.trimIndent(),
            String::class.java,
        )

    private fun columnNames(tableName: String): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT column_name
            FROM information_schema.columns
            WHERE table_schema = 'public'
              AND table_name = ?
            """.trimIndent(),
            String::class.java,
            tableName,
        )

    private fun rowCount(tableName: String): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $tableName", Int::class.java) ?: 0

    private companion object {
        private const val MIGRATION_LOCATION = "classpath:db/migration"
        private const val REQUEST_KEY = "participation-region:migration:page:1"

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer(DockerImageName.parse("postgres:16"))
    }
}
