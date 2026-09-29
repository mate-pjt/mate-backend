package kr.co.mate.mate_api.adapter.out.persistence.auth.oauth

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
class OAuthAttemptSessionCompletionMigrationTest {
    @Test
    fun `V125 accepts ready completion only for authenticated member and bounds consumption time`() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(124)
        val postgres = server.container
        val jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        jdbc.update(
            """
            INSERT INTO oauth_authorization_transactions
            (id,provider,state_digest,browser_binding_digest,nonce_digest,encrypted_pkce_verifier,return_to,return_origin,
             status,issued_at,expires_at,created_at,updated_at)
            VALUES ('00000000-0000-0000-0000-000000000234','GOOGLE','state','browser','nonce','encrypted','/bids',
                    'https://mate.example','PENDING','2026-09-28 00:00Z','2026-09-28 00:05Z','2026-09-28 00:00Z','2026-09-28 00:00Z')
            """.trimIndent(),
        )
        Flyway
            .configure()
            .dataSource(jdbc.dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("125"))
            .load()
            .migrate()
        assertThat(
            jdbc.queryForMap(
                "SELECT authenticated_account_id,session_completion_expires_at,session_completed_at FROM oauth_authorization_transactions",
            ),
        ).containsEntry(
            "authenticated_account_id",
            null,
        ).containsEntry("session_completion_expires_at", null)
            .containsEntry("session_completed_at", null)
        assertRejected(jdbc, "authenticated_account_id=7,session_completion_expires_at='2026-09-28 00:07Z'")
        jdbc.update(
            "UPDATE oauth_authorization_transactions SET status='COMPLETED',encrypted_pkce_verifier=NULL,claimed_at='2026-09-28 00:01Z',completed_at='2026-09-28 00:02Z'",
        )
        assertRejected(jdbc, "authenticated_account_id=7")
        assertRejected(jdbc, "session_completion_expires_at='2026-09-28 00:07Z'")
        assertRejected(jdbc, "session_completed_at='2026-09-28 00:03Z'")
        assertRejected(jdbc, "authenticated_account_id=7,session_completion_expires_at='2026-09-28 00:02Z'")
        jdbc.update(
            "UPDATE oauth_authorization_transactions SET authenticated_account_id=7,session_completion_expires_at='2026-09-28 00:07Z'",
        )
        assertRejected(jdbc, "session_completed_at='2026-09-28 00:01Z'")
        assertRejected(jdbc, "session_completed_at='2026-09-28 00:07Z'")
        jdbc.update("UPDATE oauth_authorization_transactions SET session_completed_at='2026-09-28 00:03Z'")
        assertThat(
            jdbc.queryForObject("SELECT session_completed_at IS NOT NULL FROM oauth_authorization_transactions", Boolean::class.java),
        ).isTrue()
    }

    private fun assertRejected(
        jdbc: JdbcTemplate,
        assignments: String,
    ) {
        assertThatThrownBy { jdbc.update("UPDATE oauth_authorization_transactions SET $assignments") }
            .isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
