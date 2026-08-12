package kr.co.mate.mate_api.adapter.out.persistence.auth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.domain.auth.enums.AuthRateLimitScope
import kr.co.mate.mate_api.domain.auth.enums.EmailVerificationChallengeStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AuthenticationFoundationMigrationTest {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun `V39 creates authentication tables and cleanup indexes`() {
        assertThat(tableNames()).contains(
            "email_verification_challenges",
            "auth_rate_limit_counters",
            "signup_grants",
            "account_login_sessions",
        )
        assertThat(indexNames("signup_grants")).contains("uq_signup_grants_active_email")
        assertThat(indexNames("email_verification_challenges")).contains(
            "idx_email_verification_challenges_pending_cleanup",
            "idx_email_verification_challenges_terminal_cleanup",
        )
        assertThat(indexNames("signup_grants")).contains("idx_signup_grants_terminal_cleanup")
        assertThat(indexNames("account_login_sessions")).contains(
            "uq_account_login_sessions_active_web",
            "idx_account_login_sessions_revoked_cleanup",
            "idx_account_login_sessions_replaced_by",
        )
    }

    @Test
    fun `DB enum checks exactly match Kotlin enums`() {
        assertThat(checkValues("chk_email_verification_challenges_status"))
            .containsExactlyInAnyOrderElementsOf(EmailVerificationChallengeStatus.entries.map(Enum<*>::name))
        assertThat(checkValues("chk_auth_rate_limit_counters_scope"))
            .containsExactlyInAnyOrderElementsOf(AuthRateLimitScope.entries.map(Enum<*>::name))
        assertThat(checkValues("chk_account_login_sessions_client_type"))
            .containsExactlyInAnyOrderElementsOf(AuthClientType.entries.map(Enum<*>::name))
        assertThat(checkValues("chk_account_login_sessions_revoke_reason"))
            .containsExactlyInAnyOrderElementsOf(AccountLoginSessionRevokeReason.entries.map(Enum<*>::name))
        assertThat(checkValues("chk_account_login_sessions_revoke_reason")).doesNotContain("EXPIRED")
    }

    @Test
    fun `replacement self reference is deferred until transaction commit`() {
        val deferred =
            jdbcTemplate.queryForObject(
                "SELECT condeferrable AND condeferred FROM pg_constraint WHERE conname = ?",
                Boolean::class.java,
                "fk_account_login_sessions_replacement",
            )
        assertThat(deferred).isTrue()
    }

    @Test
    fun `expired and locked challenges require completed timestamp`() {
        listOf("EXPIRED" to 0, "LOCKED" to 5).forEach { (status, attempts) ->
            assertThatThrownBy {
                jdbcTemplate.update(
                    """
                    INSERT INTO email_verification_challenges (
                        id, email, code_digest, status, failed_attempt_count,
                        requested_at, sent_at, expires_at, completed_at, created_at, updated_at
                    ) VALUES (?, ?, NULL, ?, ?, ?, ?, ?, NULL, ?, ?)
                    """.trimIndent(),
                    UUID.randomUUID(),
                    "${status.lowercase()}-${UUID.randomUUID()}@example.com",
                    status,
                    attempts,
                    NOW,
                    NOW.plusMinutes(1),
                    NOW.plusMinutes(10),
                    NOW,
                    NOW,
                )
            }.isInstanceOf(DataIntegrityViolationException::class.java)
        }
    }

    @Test
    fun `blank challenge code digest is rejected`() {
        assertThatThrownBy {
            jdbcTemplate.update(
                """
                INSERT INTO email_verification_challenges (
                    id, email, code_digest, status, failed_attempt_count,
                    requested_at, sent_at, expires_at, completed_at, created_at, updated_at
                ) VALUES (?, ?, '   ', 'PENDING_SEND', 0, ?, NULL, NULL, NULL, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                "blank-code-${UUID.randomUUID()}@example.com",
                NOW,
                NOW,
                NOW,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `blank signup grant token digest is rejected`() {
        val challengeId = insertVerifiedChallenge()

        assertThatThrownBy {
            jdbcTemplate.update(
                """
                INSERT INTO signup_grants (
                    id, verification_challenge_id, email, token_digest,
                    issued_at, expires_at, consumed_at, invalidated_at, created_at, updated_at
                ) VALUES (?, ?, ?, '   ', ?, ?, NULL, NULL, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                challengeId,
                "blank-grant-${UUID.randomUUID()}@example.com",
                NOW.plusMinutes(5),
                NOW.plusHours(1),
                NOW.plusMinutes(5),
                NOW.plusMinutes(5),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `blank session refresh token digest is rejected`() {
        val accountId =
            jdbcTemplate.queryForObject(
                "INSERT INTO accounts (email, password_hash, status) VALUES (?, 'hash', 'ACTIVE') RETURNING id",
                Long::class.java,
                "blank-session-${UUID.randomUUID()}@example.com",
            ) ?: error("Account를 저장할 수 없습니다.")

        assertThatThrownBy {
            jdbcTemplate.update(
                """
                INSERT INTO account_login_sessions (
                    id, account_id, client_type, refresh_token_digest,
                    refresh_expires_at, last_refreshed_at, created_at, updated_at
                ) VALUES (?, ?, 'WEB', '   ', ?, ?, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                accountId,
                NOW.plusDays(7),
                NOW,
                NOW,
                NOW,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun insertVerifiedChallenge(): UUID {
        val id = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO email_verification_challenges (
                id, email, code_digest, status, failed_attempt_count,
                requested_at, sent_at, expires_at, completed_at, created_at, updated_at
            ) VALUES (?, ?, NULL, 'VERIFIED', 0, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            "verified-${UUID.randomUUID()}@example.com",
            NOW,
            NOW.plusMinutes(1),
            NOW.plusMinutes(10),
            NOW.plusMinutes(5),
            NOW,
            NOW.plusMinutes(5),
        )
        return id
    }

    private fun tableNames(): List<String> =
        jdbcTemplate.queryForList(
            "SELECT tablename FROM pg_tables WHERE schemaname = 'public'",
            String::class.java,
        )

    private fun indexNames(tableName: String): List<String> =
        jdbcTemplate.queryForList(
            "SELECT indexname FROM pg_indexes WHERE schemaname = 'public' AND tablename = ?",
            String::class.java,
            tableName,
        )

    private fun checkValues(constraintName: String): Set<String> {
        val definition =
            jdbcTemplate.queryForObject(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = ?",
                String::class.java,
                constraintName,
            ) ?: error("제약을 찾을 수 없습니다. name=$constraintName")
        return SINGLE_QUOTED_VALUE.findAll(definition).map { it.groupValues[1] }.toSet()
    }

    companion object {
        private val SINGLE_QUOTED_VALUE = Regex("'([^']+)'")
        private val NOW = OffsetDateTime.parse("2026-08-09T10:00:00+09:00")
    }
}
