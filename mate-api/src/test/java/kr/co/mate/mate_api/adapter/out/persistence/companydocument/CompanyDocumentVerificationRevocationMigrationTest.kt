package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Testcontainers

@Testcontainers
class CompanyDocumentVerificationRevocationMigrationTest {
    @Test
    fun `V156에서 제약을 교체하고 다음 버전에서 개업일을 보존한 미인증 회사까지 검증한다`() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(156)
        val postgres = server.container
        val jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        val validated = "SELECT convalidated FROM pg_constraint WHERE conname='chk_companies_verification_lifecycle'"
        assertThat(jdbc.queryForObject(validated, Boolean::class.java)).isFalse()
        jdbc.update(
            """
            INSERT INTO companies(type,company_name,business_number,verification_status,opening_date,created_at,updated_at)
            VALUES ('CLIENT','개업일 보존','1234567891','UNVERIFIED',DATE '2020-01-02',now(),now())
            """.trimIndent(),
        )

        Flyway
            .configure()
            .dataSource(jdbc.dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("156.1"))
            .load()
            .migrate()

        assertThat(jdbc.queryForObject(validated, Boolean::class.java)).isTrue()
        val company = "SELECT opening_date FROM companies WHERE business_number='1234567891'"
        assertThat(jdbc.queryForObject(company, String::class.java)).isEqualTo("2020-01-02")
    }
}
