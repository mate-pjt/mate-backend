package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.FlywayException
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer

@Testcontainers
class BidNoticeAttachmentMetadataMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        SharedPostgresTestServers.migration.resetMigrationDatabase(36)
    }

    @Test
    @DisplayName("V37은 빈 기존 테이블에 순서·길이·활성 유일성 계약을 추가한다")
    fun migrate_emptyAttachmentTable_enforcesMetadataConstraints() {
        migrateTo(37)
        val noticeId = insertNotice("MIGRATE-EMPTY")

        insertAttachment(noticeId, 1, "가".repeat(400), null)
        assertThatThrownBy { insertAttachment(noticeId, 0, "invalid.pdf", null) }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertAttachment(noticeId, 11, "invalid.pdf", null) }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertAttachment(noticeId, 1, "duplicate.pdf", null) }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertAttachment(noticeId, 2, "가".repeat(401), null) }
            .isInstanceOf(DataAccessException::class.java)

        insertAttachment(noticeId, 1, "historical.pdf", "2026-08-01T00:00:00Z")
        assertThat(columnNames()).contains("file_order")
        assertThat(indexNames()).contains("uq_bn_attachment_active_order")
    }

    @Test
    @DisplayName("V37은 기존 첨부파일이 있으면 명시적으로 실패하고 스키마를 부분 적용하지 않는다")
    fun migrate_existingAttachment_failsWithoutPartialSchemaChange() {
        val noticeId = insertNotice("MIGRATE-EXISTING")
        jdbcTemplate.update(
            "INSERT INTO bid_notice_attachments (bid_notice_id, file_name, file_url) VALUES (?, ?, ?)",
            noticeId,
            "legacy.pdf",
            "https://legacy.example/file",
        )

        assertThatThrownBy { migrateTo(37) }
            .isInstanceOf(FlywayException::class.java)
            .hasStackTraceContaining("does not define a legacy attachment backfill")

        assertThat(columnNames()).doesNotContain("file_order")
        assertThat(indexNames()).doesNotContain("uq_bn_attachment_active_order")
        assertThat(
            jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bid_notice_attachments", Int::class.java),
        ).isOne()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '37'",
                Int::class.java,
            ),
        ).isZero()
    }

    private fun insertNotice(bidNtceNo: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
                VALUES (?, '00', 'migration notice', 'CONSTRUCTION', 'NORMAL')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                bidNtceNo,
            ),
        )

    private fun insertAttachment(
        noticeId: Long,
        order: Int,
        name: String,
        deletedAt: String?,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_attachments (bid_notice_id, file_order, file_name, file_url, deleted_at)
            VALUES (?, ?, ?, 'https://www.g2b.go.kr/file', CAST(? AS TIMESTAMPTZ))
            """.trimIndent(),
            noticeId,
            order,
            name,
            deletedAt,
        )
    }

    private fun columnNames(): List<String> =
        jdbcTemplate.queryForList(
            "SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'bid_notice_attachments'",
            String::class.java,
        )

    private fun indexNames(): List<String> =
        jdbcTemplate.queryForList(
            "SELECT indexname FROM pg_indexes WHERE schemaname = 'public' AND tablename = 'bid_notice_attachments'",
            String::class.java,
        )

    private fun migrateTo(version: Int) {
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations(MIGRATION_LOCATION)
            .target(MigrationVersion.fromVersion(version.toString()))
            .load()
            .migrate()
    }

    private fun flyway(): Flyway =
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations(MIGRATION_LOCATION)
            .cleanDisabled(false)
            .load()

    private companion object {
        private const val MIGRATION_LOCATION = "classpath:db/migration"

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = kr.co.mate.mate_api.SharedPostgresTestServers.migration.container
    }
}
