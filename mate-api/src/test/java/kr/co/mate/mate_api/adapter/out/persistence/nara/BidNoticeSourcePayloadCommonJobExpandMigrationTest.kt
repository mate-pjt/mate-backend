package kr.co.mate.mate_api.adapter.out.persistence.nara

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.FlywayException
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

/**
 * 공고 목록 원문을 공통 처리 Job으로 이전하기 전에 V17 Expand migration의 비파괴 계약을 검증한다.
 */
@Testcontainers
class BidNoticeSourcePayloadCommonJobExpandMigrationTest {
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
        migrateToVersion(16)
    }

    @Test
    @DisplayName("V17은 기존 공고 원문과 전용 실행 상태 구조를 보존한다")
    fun migrate_existingBidNoticePayload_preservesDataAndLegacyProcessingSchema() {
        val sourcePayloadId = insertLegacyPayload("bid-notice:legacy:page:1")

        migrateToVersion(17)

        val row =
            jdbcTemplate.queryForMap(
                """
                SELECT
                    request_key,
                    request_params::text AS request_params,
                    payload_json::text AS payload_json,
                    status,
                    processing_attempt_count,
                    succeeded_item_count,
                    failed_item_count,
                    processing_job_id
                FROM bid_notice_source_payloads
                WHERE id = ?
                """.trimIndent(),
                sourcePayloadId,
            )

        assertThat(row["request_key"]).isEqualTo("bid-notice:legacy:page:1")
        assertThat(row["request_params"]).isEqualTo("{\"pageNo\": 1}")
        assertThat(row["payload_json"]).isEqualTo("{\"response\": {}}")
        assertThat(row["status"]).isEqualTo("PROCESSED")
        assertThat(row["processing_attempt_count"]).isEqualTo(1)
        assertThat(row["succeeded_item_count"]).isEqualTo(2)
        assertThat(row["failed_item_count"]).isEqualTo(0)
        assertThat(row["processing_job_id"]).isNull()

        assertThat(columnNames("bid_notice_source_payloads"))
            .contains(
                "processing_job_id",
                "status",
                "processed_at",
                "error_message",
                "processing_token",
                "processing_started_at",
                "processing_attempt_count",
                "next_retry_at",
                "succeeded_item_count",
                "failed_item_count",
            )
        assertThat(nullableColumn("bid_notice_source_payloads", "processing_job_id")).isTrue()
        assertThat(indexNames("bid_notice_source_payloads"))
            .contains(
                "idx_bn_source_payloads_status",
                "idx_bn_source_payloads_next_retry_at",
                "idx_bn_source_payloads_processing_started_at",
            )
        assertThat(constraintNames("bid_notice_source_payloads"))
            .contains(
                "chk_bn_source_payload_status",
                "chk_bn_source_payload_processing_has_token",
                "chk_bn_source_payload_retry_wait_has_next_retry_at",
                "chk_bn_source_payload_processed_has_counts",
            )
    }

    @Test
    @DisplayName("V17은 공통 Job DB 유형에 공고 목록을 허용한다")
    fun migrate_processingJobPayloadType_allowsBidNoticeListOnlyWithinKnownTypes() {
        migrateToVersion(17)

        assertThat(insertProcessingJob("BID_NOTICE_LIST", "bid-notice:job:1")).isPositive()
        assertThat(insertProcessingJob("PARTICIPATION_REGION", "participation-region:job:1")).isPositive()
        assertThatThrownBy {
            insertProcessingJob("UNKNOWN", "unknown:job:1")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("V17의 nullable Job 연결은 기존 행을 허용하고 연결된 행에는 FK와 1대1을 보장한다")
    fun migrate_processingJobLink_allowsNullAndEnforcesForeignKeyAndUniqueness() {
        val firstPayloadId = insertLegacyPayload("bid-notice:legacy:page:1")
        val secondPayloadId = insertLegacyPayload("bid-notice:legacy:page:2")
        migrateToVersion(17)

        val processingJobId = insertProcessingJob("BID_NOTICE_LIST", "bid-notice:job:1")
        updateProcessingJobId(firstPayloadId, processingJobId)

        assertThatThrownBy {
            updateProcessingJobId(secondPayloadId, Long.MAX_VALUE)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            updateProcessingJobId(secondPayloadId, processingJobId)
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bid_notice_source_payloads WHERE processing_job_id IS NULL",
                Int::class.java,
            ),
        ).isEqualTo(1)
    }

    @Test
    @DisplayName("V18은 공통 Job과 연결되지 않은 공고 목록 원문이 있으면 명시적으로 중단된다")
    fun migrate_contractWithUnlinkedPayload_failsExplicitly() {
        insertLegacyPayload("bid-notice:unlinked:page:1")
        migrateToVersion(17)

        assertThatThrownBy { migrateToVersion(18) }
            .isInstanceOf(FlywayException::class.java)
            .hasStackTraceContaining("공통 처리 Job과 연결되지 않은 공고 목록 원문이 있습니다")
    }

    @Test
    @DisplayName("V18은 모든 원문의 Job 연결을 확인한 뒤 구식 실행 상태 구조를 제거한다")
    fun migrate_contractWithLinkedPayload_enforcesJobLinkAndRemovesLegacyProcessingSchema() {
        val sourcePayloadId = insertLegacyPayload("bid-notice:linked:page:1")
        migrateToVersion(17)
        val processingJobId = insertProcessingJob("BID_NOTICE_LIST", "bid-notice:linked:page:1")
        updateProcessingJobId(sourcePayloadId, processingJobId)

        migrateToVersion(18)

        assertThat(nullableColumn("bid_notice_source_payloads", "processing_job_id")).isFalse()
        assertThat(columnNames("bid_notice_source_payloads"))
            .contains("processing_job_id", "payload_json", "item_count", "collection_run_id", "collection_operation")
            .doesNotContain(
                "status",
                "processed_at",
                "error_message",
                "processing_token",
                "processing_started_at",
                "processing_attempt_count",
                "next_retry_at",
                "succeeded_item_count",
                "failed_item_count",
            )
        assertThat(indexNames("bid_notice_source_payloads"))
            .doesNotContain(
                "idx_bn_source_payloads_status",
                "idx_bn_source_payloads_next_retry_at",
                "idx_bn_source_payloads_processing_started_at",
            )
        assertThat(constraintNames("bid_notice_source_payloads"))
            .contains(
                "fk_bid_notice_source_payloads_processing_job",
                "uq_bid_notice_source_payloads_processing_job",
                "chk_bid_notice_source_payload_item_count_non_negative",
            ).doesNotContain(
                "chk_bn_source_payload_status",
                "chk_bn_source_payload_processing_attempt_count_non_negative",
                "chk_bn_source_payload_succeeded_item_count_non_negative",
                "chk_bn_source_payload_failed_item_count_non_negative",
                "chk_bn_source_payload_processing_has_token",
                "chk_bn_source_payload_retry_wait_has_next_retry_at",
                "chk_bn_source_payload_processed_has_counts",
            )
        assertThatThrownBy { insertContractPayloadWithoutJob("bid-notice:missing-job") }
            .isInstanceOf(DataIntegrityViolationException::class.java)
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

    private fun migrateToVersion(version: Int) {
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations(MIGRATION_LOCATION)
            .target(MigrationVersion.fromVersion(version.toString()))
            .load()
            .migrate()
    }

    private fun insertLegacyPayload(requestKey: String): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_source_payloads (
                source,
                operation,
                collection_mode,
                request_key,
                request_params,
                payload_json,
                fetched_at,
                processed_at,
                status,
                item_count,
                processing_attempt_count,
                succeeded_item_count,
                failed_item_count
            ) VALUES (
                'NARA',
                'getBidPblancListInfoServc',
                'INCREMENTAL',
                ?,
                CAST('{"pageNo":1}' AS jsonb),
                CAST('{"response":{}}' AS jsonb),
                ?,
                ?,
                'PROCESSED',
                2,
                1,
                2,
                0
            )
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            requestKey,
            OffsetDateTime.parse("2026-07-15T10:00:00+09:00"),
            OffsetDateTime.parse("2026-07-15T10:00:01+09:00"),
        ) ?: error("migration 검증용 공고 목록 원문을 저장할 수 없습니다.")

    private fun insertProcessingJob(
        payloadType: String,
        requestKey: String,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_source_payload_processing_jobs (
                payload_type,
                request_key,
                status
            ) VALUES (?, ?, 'RECEIVED')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            payloadType,
            requestKey,
        ) ?: error("migration 검증용 공통 처리 Job을 저장할 수 없습니다.")

    private fun updateProcessingJobId(
        sourcePayloadId: Long,
        processingJobId: Long,
    ) {
        jdbcTemplate.update(
            "UPDATE bid_notice_source_payloads SET processing_job_id = ? WHERE id = ?",
            processingJobId,
            sourcePayloadId,
        )
    }

    private fun insertContractPayloadWithoutJob(requestKey: String) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_source_payloads (
                source,
                operation,
                collection_mode,
                request_key,
                request_params,
                payload_json,
                fetched_at,
                item_count
            ) VALUES (
                'NARA',
                'getBidPblancListInfoServc',
                'INCREMENTAL',
                ?,
                CAST('{"pageNo":1}' AS jsonb),
                CAST('{"response":{}}' AS jsonb),
                ?,
                0
            )
            """.trimIndent(),
            requestKey,
            OffsetDateTime.parse("2026-07-15T10:00:00+09:00"),
        )
    }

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

    private fun nullableColumn(
        tableName: String,
        columnName: String,
    ): Boolean =
        jdbcTemplate.queryForObject(
            """
            SELECT is_nullable = 'YES'
            FROM information_schema.columns
            WHERE table_schema = 'public'
              AND table_name = ?
              AND column_name = ?
            """.trimIndent(),
            Boolean::class.java,
            tableName,
            columnName,
        ) ?: false

    private fun indexNames(tableName: String): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT indexname
            FROM pg_indexes
            WHERE schemaname = 'public'
              AND tablename = ?
            """.trimIndent(),
            String::class.java,
            tableName,
        )

    private fun constraintNames(tableName: String): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT constraint_name
            FROM information_schema.table_constraints
            WHERE table_schema = 'public'
              AND table_name = ?
            """.trimIndent(),
            String::class.java,
            tableName,
        )

    private companion object {
        private const val MIGRATION_LOCATION = "classpath:db/migration"

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer(DockerImageName.parse("postgres:16"))
    }
}
