package kr.co.mate.mate_api.adapter.out.persistence.auth.agreement

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Testcontainers

/** V168이 비어 있던 v1 약관 전문만 채우고 표에 이미 있던 값은 건드리지 않는지 검증한다. */
@Testcontainers
class AgreementTermsContentMigrationTest {
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(167)
        val postgres = server.container
        jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
    }

    @Test
    fun `두 약관의 전문을 제목과 빈칸 표시 없이 채우고 버전과 게시 정보는 그대로 둔다`() {
        val before = rowsWithoutContent()
        assertThat(contents().values).containsOnlyNulls()

        migrateToV168()

        assertThat(rowsWithoutContent()).isEqualTo(before)
        val contents = contents()
        assertThat(contents.keys).containsExactly("PRIVACY_POLICY", "TERMS_OF_SERVICE")
        contents.forEach { (code, content) ->
            assertThat(content)
                .describedAs(code)
                .isNotBlank()
                .isEqualTo(content?.trim())
                .doesNotContain("[M]", "000-000")
                .contains("제12조", "부칙")
                .endsWith("2026년 12월 24일부터 시행합니다.")
        }
        // 제목은 title 열이 따로 가지므로 전문 첫 줄에 다시 나오면 화면에 두 번 보인다.
        assertThat(contents["TERMS_OF_SERVICE"]).startsWith("제1조 (목적)\n")
        assertThat(contents["PRIVACY_POLICY"]).doesNotStartWith("개인정보 처리방침").contains("\n\n제1조 (개인정보의 처리 목적)\n")
    }

    @Test
    fun `이미 등록된 전문은 덮어쓰지 않는다`() {
        jdbc.update("UPDATE agreement_terms SET content = '먼저 등록한 전문' WHERE code = 'TERMS_OF_SERVICE' AND version = 'v1'")

        migrateToV168()

        assertThat(contents()["TERMS_OF_SERVICE"]).isEqualTo("먼저 등록한 전문")
        assertThat(contents()["PRIVACY_POLICY"]).contains("제12조")
    }

    @Test
    fun `전문을 넣을 v1 약관이 없으면 조용히 넘어가지 않고 실패한다`() {
        jdbc.update("DELETE FROM agreement_terms WHERE code = 'PRIVACY_POLICY'")

        assertThatThrownBy { migrateToV168() }.hasMessageContaining("v1 약관 전문이 등록되지 않았습니다")
        assertThat(contents()["TERMS_OF_SERVICE"]).isNull()
    }

    private fun contents(): Map<String, String?> =
        jdbc
            .queryForList("SELECT code, content FROM agreement_terms WHERE version = 'v1' ORDER BY code")
            .associate { it["code"] as String to it["content"] as String? }

    private fun rowsWithoutContent() =
        jdbc.queryForList(
            "SELECT code, version, title, required, is_current, published_at, created_at FROM agreement_terms ORDER BY code, version",
        )

    private fun migrateToV168() {
        val postgres = SharedPostgresTestServers.migration.container
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("168"))
            .load()
            .migrate()
    }
}
