package kr.co.mate.mate_api.adapter.out.persistence.companypreference

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID

@Testcontainers
class CompanyBidNoticePreferenceMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        SharedPostgresTestServers.migration.resetMigrationDatabase(73)
    }

    @Test
    fun `V74는 기존 회사를 미설정으로 유지하고 명시적 ANY와 고정 구간만 저장한다`() {
        val companyId = insertCompany()

        flyway().migrate()

        assertThat(preference(companyId)).isNull()
        supportedValues.forEach { value ->
            jdbcTemplate.update(
                "UPDATE companies SET preferred_bid_notice_amount_range = ? WHERE id = ?",
                value,
                companyId,
            )
            assertThat(preference(companyId)).isEqualTo(value)
        }
        jdbcTemplate.update("UPDATE companies SET preferred_bid_notice_amount_range = NULL WHERE id = ?", companyId)
        assertThat(preference(companyId)).isNull()
    }

    @Test
    fun `V74 제약은 알 수 없는 금액 구간을 거부한다`() {
        val companyId = insertCompany()
        flyway().migrate()

        assertThatThrownBy {
            jdbcTemplate.update(
                "UPDATE companies SET preferred_bid_notice_amount_range = 'CUSTOM' WHERE id = ?",
                companyId,
            )
        }.isInstanceOf(DataAccessException::class.java)
    }

    @Test
    fun `V74 컬럼은 nullable이고 default가 없어 migration 이후 생략 insert도 미설정 null이다`() {
        flyway().migrate()

        val column =
            jdbcTemplate.queryForMap(
                """
                SELECT is_nullable, column_default
                FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND table_name = 'companies'
                  AND column_name = 'preferred_bid_notice_amount_range'
                """.trimIndent(),
            )
        val companyId = insertCompany()

        assertThat(column["is_nullable"]).isEqualTo("YES")
        assertThat(column["column_default"]).isNull()
        assertThat(preference(companyId)).isNull()
    }

    private fun insertCompany(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO companies(type, company_name, business_number, representative_name, verification_status)
                VALUES ('CLIENT', 'MAT-120 migration', ?, '대표자', 'LEGACY')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                UUID
                    .randomUUID()
                    .toString()
                    .filter(Char::isDigit)
                    .padEnd(10, '0')
                    .take(10),
            ),
        )

    private fun preference(companyId: Long): String? =
        jdbcTemplate.queryForObject(
            "SELECT preferred_bid_notice_amount_range FROM companies WHERE id = ?",
            String::class.java,
            companyId,
        )

    private fun flyway(): Flyway =
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("74"))
            .load()

    private companion object {
        val supportedValues =
            listOf(
                "BELOW_100_MILLION",
                "FROM_100_MILLION_TO_500_MILLION",
                "FROM_500_MILLION_TO_1_BILLION",
                "FROM_1_BILLION_TO_5_BILLION",
                "AT_LEAST_5_BILLION",
                "ANY",
            )

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = SharedPostgresTestServers.migration.container
    }
}
