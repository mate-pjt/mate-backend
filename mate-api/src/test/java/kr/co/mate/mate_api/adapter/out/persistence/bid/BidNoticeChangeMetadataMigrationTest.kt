package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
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
class BidNoticeChangeMetadataMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        SharedPostgresTestServers.migration.resetMigrationDatabase(37)
    }

    @Test
    @DisplayName("V38은 기존 상태를 보존하고 nullable 정정 시각과 4000자 사유 컬럼을 추가한다")
    fun migrate_existingNotice_preservesStatusAndAddsNullableMetadataColumns() {
        val noticeId = insertExistingNotice()

        migrateTo(38)

        val row = jdbcTemplate.queryForMap("SELECT * FROM bid_notices WHERE id = ?", noticeId)
        assertThat(row["status"]).isEqualTo("CANCELLED")
        assertThat(row["notice_changed_at"]).isNull()
        assertThat(row["change_reason"]).isNull()

        val columns =
            jdbcTemplate
                .queryForList(
                    """
                    SELECT column_name, is_nullable, character_maximum_length
                    FROM information_schema.columns
                    WHERE table_schema = 'public'
                      AND table_name = 'bid_notices'
                      AND column_name IN ('notice_changed_at', 'change_reason')
                    """.trimIndent(),
                ).associateBy { it["column_name"] as String }
        assertThat(columns["notice_changed_at"]?.get("is_nullable")).isEqualTo("YES")
        assertThat(columns["change_reason"]?.get("is_nullable")).isEqualTo("YES")
        assertThat(columns["change_reason"]?.get("character_maximum_length")).isEqualTo(4_000)

        jdbcTemplate.update("UPDATE bid_notices SET change_reason = ? WHERE id = ?", "가".repeat(4_000), noticeId)
        assertThatThrownBy {
            jdbcTemplate.update("UPDATE bid_notices SET change_reason = ? WHERE id = ?", "가".repeat(4_001), noticeId)
        }.isInstanceOf(DataAccessException::class.java)
    }

    private fun insertExistingNotice(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
                VALUES ('MAT65-MIGRATION', '00', '기존 취소공고', 'CONSTRUCTION', 'CANCELLED')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
            ),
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
