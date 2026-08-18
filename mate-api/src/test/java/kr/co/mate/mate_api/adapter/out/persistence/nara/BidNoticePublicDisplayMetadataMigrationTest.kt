package kr.co.mate.mate_api.adapter.out.persistence.nara

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer

@Testcontainers
class BidNoticePublicDisplayMetadataMigrationTest {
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
        SharedPostgresTestServers.migration.resetMigrationDatabase(42)
    }

    @Test
    @DisplayName("V43은 기존 공고를 보존하고 표시 시각을 nullable 컬럼으로 추가한다")
    fun migrate_existingNotice_preservesDataAndAddsNullableColumns() {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
            VALUES ('V43-EXISTING', '00', '기존 공고', 'CONSTRUCTION', 'NORMAL')
            """.trimIndent(),
        )

        flyway().migrate()

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT notice_name FROM bid_notices WHERE bid_ntce_no = 'V43-EXISTING'",
                String::class.java,
            ),
        ).isEqualTo("기존 공고")
        assertThat(
            jdbcTemplate
                .queryForMap(
                    """
                    SELECT notice_published_at, bid_qualification_registration_deadline_at
                    FROM bid_notices
                    WHERE bid_ntce_no = 'V43-EXISTING'
                    """.trimIndent(),
                ).values,
        ).containsOnlyNulls()
        assertThat(nullableColumn("notice_published_at")).isTrue()
        assertThat(nullableColumn("bid_qualification_registration_deadline_at")).isTrue()
        assertThat(indexExists("idx_bid_notices_notice_published_at")).isTrue()
    }

    private fun nullableColumn(columnName: String): Boolean =
        jdbcTemplate.queryForObject(
            """
            SELECT is_nullable = 'YES'
            FROM information_schema.columns
            WHERE table_schema = 'public'
              AND table_name = 'bid_notices'
              AND column_name = ?
            """.trimIndent(),
            Boolean::class.java,
            columnName,
        ) ?: false

    private fun indexExists(indexName: String): Boolean =
        jdbcTemplate.queryForObject(
            """
            SELECT EXISTS (
                SELECT 1
                FROM pg_indexes
                WHERE schemaname = 'public'
                  AND indexname = ?
            )
            """.trimIndent(),
            Boolean::class.java,
            indexName,
        ) ?: false

    private fun flyway(target: String? = null): Flyway {
        val configuration =
            Flyway
                .configure()
                .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
                .locations(MIGRATION_LOCATION)
                .cleanDisabled(false)
        if (target != null) configuration.target(MigrationVersion.fromVersion(target))
        return configuration.load()
    }

    private companion object {
        private const val MIGRATION_LOCATION = "classpath:db/migration"

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = kr.co.mate.mate_api.SharedPostgresTestServers.migration.container
    }
}
