package kr.co.mate.mate_api.adapter.out.persistence.auth.socialsignup

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Testcontainers

@Testcontainers
class SocialSignupAttemptOriginMigrationTest {
    @Test
    fun `V126 requires a saved nonblank origin with no surrounding spaces`() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(125)
        val postgres = server.container
        val jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        Flyway
            .configure()
            .dataSource(jdbc.dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("126"))
            .load()
            .migrate()
        for (origin in listOf(null, "", "   ", " https://mate.example", "https://mate.example ")) {
            assertThatThrownBy { insert(jdbc, origin) }.isInstanceOf(DataIntegrityViolationException::class.java)
        }
        insert(jdbc, "https://mate.example")
        assertThat(jdbc.queryForObject("SELECT return_origin FROM social_signup_transactions", String::class.java))
            .isEqualTo("https://mate.example")
    }

    private fun insert(
        jdbc: JdbcTemplate,
        origin: String?,
    ) {
        jdbc.update(
            """
            INSERT INTO social_signup_transactions
            (id,provider,subject,token_digest,verified_email,return_to,return_origin,status,issued_at,expires_at,created_at,updated_at)
            VALUES ('11111111-1111-4111-8111-111111111111','GOOGLE','subject','binding','a@example.com','/bids',?,
            'PENDING','2026-09-28 00:00Z','2026-09-28 00:15Z','2026-09-28 00:00Z','2026-09-28 00:00Z')
            """.trimIndent(),
            origin,
        )
    }
}
