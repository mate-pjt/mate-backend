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
 * 면허제한 원문을 공통 처리 Job으로 이전하기 전에 V19 Expand migration의 비파괴 계약을 검증한다.
 */
@Testcontainers
class BidNoticeLicenseLimitSourcePayloadCommonJobExpandMigrationTest {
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
        migrateToVersion(18)
    }

    @Test
    @DisplayName("V19는 기존 면허제한 원문과 전용 실행 상태 구조를 보존한다")
    fun migrate_existingLicenseLimitPayload_preservesDataAndLegacyProcessingSchema() {
        val sourcePayloadId = insertLegacyPayload("license-limit:legacy:page:1")

        migrateToVersion(19)

        val row =
            jdbcTemplate.queryForMap(
                """
                SELECT
                    request_key,
                    request_params::text AS request_params,
                    payload_json::text AS payload_json,
                    status,
                    succeeded_item_count,
                    failed_item_count,
                    processing_job_id
                FROM bid_notice_license_limit_source_payloads
                WHERE id = ?
                """.trimIndent(),
                sourcePayloadId,
            )

        assertThat(row["request_key"]).isEqualTo("license-limit:legacy:page:1")
        assertThat(row["request_params"]).isEqualTo("{\"pageNo\": 1}")
        assertThat(row["payload_json"]).isEqualTo("{\"response\": {}}")
        assertThat(row["status"]).isEqualTo("PROCESSED")
        assertThat(row["succeeded_item_count"]).isEqualTo(2)
        assertThat(row["failed_item_count"]).isEqualTo(0)
        assertThat(row["processing_job_id"]).isNull()

        assertThat(columnNames("bid_notice_license_limit_source_payloads"))
            .contains(
                "processing_job_id",
                "status",
                "processed_at",
                "error_message",
                "succeeded_item_count",
                "failed_item_count",
            )
        assertThat(nullableColumn("bid_notice_license_limit_source_payloads", "processing_job_id")).isTrue()
        assertThat(constraintNames("bid_notice_license_limit_source_payloads"))
            .contains(
                "fk_bn_license_payload_processing_job",
                "uq_bn_license_payload_processing_job",
                "chk_bn_license_payload_status",
                "chk_bn_license_payload_processed_has_counts",
            )
    }

    @Test
    @DisplayName("V19는 기존 공통 Job 유형과 면허제한 유형만 허용한다")
    fun migrate_processingJobPayloadType_allowsLicenseLimitWithinKnownTypes() {
        migrateToVersion(19)

        assertThat(insertProcessingJob("LICENSE_LIMIT", "license-limit:job:1")).isPositive()
        assertThat(insertProcessingJob("BID_NOTICE_LIST", "bid-notice:job:1")).isPositive()
        assertThat(insertProcessingJob("PARTICIPATION_REGION", "participation-region:job:1")).isPositive()
        assertThatThrownBy {
            insertProcessingJob("UNKNOWN", "unknown:job:1")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("V19의 nullable Job 연결은 FK와 1대1 및 연결된 Job 삭제 제한을 보장한다")
    fun migrate_processingJobLink_allowsNullAndEnforcesForeignKeyUniquenessAndDeleteRestriction() {
        val firstPayloadId = insertLegacyPayload("license-limit:legacy:page:1")
        val secondPayloadId = insertLegacyPayload("license-limit:legacy:page:2")
        migrateToVersion(19)

        val processingJobId = insertProcessingJob("LICENSE_LIMIT", "license-limit:job:1")
        updateProcessingJobId(firstPayloadId, processingJobId)

        assertThatThrownBy {
            updateProcessingJobId(secondPayloadId, Long.MAX_VALUE)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            updateProcessingJobId(secondPayloadId, processingJobId)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update("DELETE FROM nara_source_payload_processing_jobs WHERE id = ?", processingJobId)
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bid_notice_license_limit_source_payloads WHERE processing_job_id IS NULL",
                Int::class.java,
            ),
        ).isEqualTo(1)
    }

    @Test
    @DisplayName("V20은 공통 Job과 연결되지 않은 면허제한 원문이 있으면 중단한다")
    fun migrateToContract_withUnlinkedPayload_fails() {
        insertLegacyPayload("license-limit:unlinked")
        migrateToVersion(19)

        assertThatThrownBy { migrateToVersion(20) }
            .isInstanceOf(FlywayException::class.java)
            .hasMessageContaining("공통 처리 Job과 연결되지 않은 면허제한 원문")
    }

    @Test
    @DisplayName("V20은 Job 연결을 필수화하고 구식 상태 구조만 제거한다")
    fun migrateToContract_withLinkedPayload_removesLegacyProcessingSchema() {
        val payloadId = insertLegacyPayload("license-limit:linked")
        migrateToVersion(19)
        val processingJobId = insertProcessingJob("LICENSE_LIMIT", "license-limit:linked")
        updateProcessingJobId(payloadId, processingJobId)

        migrateToVersion(20)

        assertThat(nullableColumn("bid_notice_license_limit_source_payloads", "processing_job_id")).isFalse()
        assertThat(columnNames("bid_notice_license_limit_source_payloads"))
            .contains("processing_job_id", "item_count")
            .doesNotContain(
                "status",
                "processed_at",
                "error_message",
                "succeeded_item_count",
                "failed_item_count",
            )
        assertThat(constraintNames("bid_notice_license_limit_source_payloads"))
            .contains(
                "fk_bn_license_payload_processing_job",
                "uq_bn_license_payload_processing_job",
                "chk_bn_license_payload_item_count_non_negative",
            ).doesNotContain(
                "chk_bn_license_payload_status",
                "chk_bn_license_payload_succeeded_count_non_negative",
                "chk_bn_license_payload_failed_count_non_negative",
                "chk_bn_license_payload_processed_has_counts",
            )
        assertThat(indexNames("bid_notice_license_limit_source_payloads"))
            .doesNotContain("idx_bn_license_payloads_status")

        assertThatThrownBy {
            jdbcTemplate.update(
                "UPDATE bid_notice_license_limit_source_payloads SET item_count = -1 WHERE id = ?",
                payloadId,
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
            INSERT INTO bid_notice_license_limit_source_payloads (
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
                failed_item_count
            ) VALUES (
                'NARA',
                'getBidPblancListInfoLicenseLimit',
                ?,
                CAST('{"pageNo":1}' AS jsonb),
                CAST('{"response":{}}' AS jsonb),
                ?,
                ?,
                'PROCESSED',
                2,
                2,
                0
            )
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            requestKey,
            OffsetDateTime.parse("2026-07-15T10:00:00+09:00"),
            OffsetDateTime.parse("2026-07-15T10:00:01+09:00"),
        ) ?: error("migration 검증용 면허제한 원문을 저장할 수 없습니다.")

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
            "UPDATE bid_notice_license_limit_source_payloads SET processing_job_id = ? WHERE id = ?",
            processingJobId,
            sourcePayloadId,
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

    private fun indexNames(tableName: String): List<String> =
        jdbcTemplate.queryForList(
            "SELECT indexname FROM pg_indexes WHERE schemaname = 'public' AND tablename = ?",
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
