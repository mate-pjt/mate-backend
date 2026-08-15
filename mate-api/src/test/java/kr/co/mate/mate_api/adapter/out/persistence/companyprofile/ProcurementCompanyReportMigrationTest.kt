package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName

@Testcontainers
class ProcurementCompanyReportMigrationTest {
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        val dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbc = JdbcTemplate(dataSource)
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .cleanDisabled(false)
            .load()
            .also(Flyway::clean)
            .migrate()
    }

    @Test
    fun `V62은 report ingest가 소유하는 여섯 table만 생성한다`() {
        val tables =
            jdbc.queryForList(
                """
                SELECT table_name
                FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND table_name LIKE 'procurement_company%'
                ORDER BY table_name
                """.trimIndent(),
                String::class.java,
            )

        assertThat(tables)
            .containsExactly(
                "procurement_company_capability_observations",
                "procurement_company_certification_observations",
                "procurement_company_report_companies",
                "procurement_company_report_failures",
                "procurement_company_report_snapshots",
                "procurement_company_report_upload_requests",
            )
    }

    @Test
    fun `business number는 report company에만 있고 국내실적과 effective proposal column은 없다`() {
        val columns =
            jdbc.queryForList(
                """
                SELECT table_name || '.' || column_name
                FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND table_name LIKE 'procurement_company%'
                ORDER BY table_name, ordinal_position
                """.trimIndent(),
                String::class.java,
            )

        assertThat(columns).contains("procurement_company_report_companies.business_number")
        assertThat(columns.filter { it.endsWith(".business_number") })
            .containsExactly("procurement_company_report_companies.business_number")
        assertThat(columns.joinToString(" ").lowercase())
            .doesNotContain("domestic", "performance", "effective", "proposal")
        assertThat(columns.filter { it.substringAfter('.') == "company_id" }).isEmpty()
    }

    @Test
    fun `V62은 bounded text digest amount count status와 lifecycle 제약을 선언한다`() {
        val definitions =
            jdbc
                .queryForList(
                    """
                    SELECT table_row.relname || ':' || pg_get_constraintdef(constraint_row.oid)
                    FROM pg_constraint constraint_row
                    JOIN pg_class table_row ON table_row.oid = constraint_row.conrelid
                    WHERE table_row.relname LIKE 'procurement_company%'
                    ORDER BY table_row.relname, constraint_row.conname
                    """.trimIndent(),
                    String::class.java,
                ).joinToString(" ")

        assertThat(definitions)
            .contains("char_length((report_name)::text)", "content_sha256", "^[0-9a-f]{64}$")
            .contains("row_fingerprint")
            .contains("business_number", "^[0-9]{10}$", "amount_krw", ">= (0)::numeric")
            .contains("RECEIVED", "PROCESSING", "PROCESSED", "PARTIALLY_PROCESSED", "FAILED")
            .contains("processing_started_at", "processed_at", "success_row_count", "failure_row_count")
            .contains(
                "char_length((raw_industry_name)::text)",
                "char_length((raw_value)::text)",
                "char_length((failure_message)::text)",
            )

        val authoritativeIndex =
            jdbc.queryForObject(
                """
                SELECT indexdef FROM pg_indexes
                WHERE schemaname='public'
                  AND indexname='idx_procurement_company_report_snapshots_authoritative'
                """.trimIndent(),
                String::class.java,
            )
        assertThat(authoritativeIndex).contains("WHERE ((status)::text = 'PROCESSED'::text)")
    }

    private companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer(DockerImageName.parse("postgres:latest"))
    }
}
