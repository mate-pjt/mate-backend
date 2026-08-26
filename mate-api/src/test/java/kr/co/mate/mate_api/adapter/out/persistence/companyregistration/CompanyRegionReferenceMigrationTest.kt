package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Testcontainers

/** V86의 회사 지역 참조와 기존 주소 backfill이 runtime 선택 규칙과 같은 결과를 만드는지 검증한다. */
@Testcontainers
class CompanyRegionReferenceMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(85)
        val postgres = server.container
        jdbcTemplate = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
    }

    @Test
    fun `V86은 가장 구체적인 단일 지역만 기존 회사 주소에 연결한다`() {
        insertCompany("1000000001", "충청남도  금산군 금산읍 중앙로 1")
        insertCompany("1000000002", "세종특별자치시 나성로 1")
        insertCompany("1000000003", "중구 중앙로 1")
        insertCompany("1000000004", "알 수 없는 주소")

        migrateToV86()

        assertThat(companyRegionCode("1000000001")).isEqualTo("44710")
        assertThat(companyRegionCode("1000000002")).isEqualTo("36110")
        assertThat(companyRegionCode("1000000003")).isNull()
        assertThat(companyRegionCode("1000000004")).isNull()
    }

    @Test
    fun `V86 회사 지역은 존재하는 지역만 참조할 수 있다`() {
        insertCompany("1000000005", "충청남도 금산군 금산읍 중앙로 1")
        migrateToV86()

        assertThatThrownBy {
            jdbcTemplate.update("UPDATE companies SET region_id = -1 WHERE business_number = '1000000005'")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun insertCompany(
        businessNumber: String,
        baseAddress: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO companies(type, company_name, business_number, base_address, verification_status)
            VALUES ('CLIENT', ?, ?, ?, 'UNVERIFIED')
            """.trimIndent(),
            "테스트 $businessNumber",
            businessNumber,
            baseAddress,
        )
    }

    private fun companyRegionCode(businessNumber: String): String? =
        jdbcTemplate.queryForObject(
            """
            SELECT region.code
            FROM companies company
            LEFT JOIN regions region ON region.id = company.region_id
            WHERE company.business_number = ?
            """.trimIndent(),
            String::class.java,
            businessNumber,
        )

    private fun migrateToV86() {
        Flyway
            .configure()
            .dataSource(jdbcTemplate.dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("86"))
            .load()
            .migrate()
    }
}
