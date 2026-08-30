package kr.co.mate.mate_api.adapter.out.persistence.notificationemail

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
import java.time.OffsetDateTime
import java.util.UUID

/** V97 알림 이메일 설정과 최신 인증 challenge의 DB 불변식을 검증한다. */
@Testcontainers
class NotificationRecipientEmailMigrationTest {
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(96)
        val postgres = server.container
        jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        migrateToV97()
    }

    @Test
    fun `signup selection may keep alternate email but alternate selection requires it`() {
        val accountId = insertAccount("owner@example.com")

        jdbc.update(
            """
            INSERT INTO account_notification_email_settings
                (account_id, alternate_email, recipient_type, created_at, updated_at)
            VALUES (?, 'notice@example.com', 'SIGNUP_EMAIL', ?, ?)
            """.trimIndent(),
            accountId,
            NOW,
            NOW,
        )

        assertThat(
            jdbc.queryForObject(
                "SELECT alternate_email FROM account_notification_email_settings WHERE account_id=?",
                String::class.java,
                accountId,
            ),
        ).isEqualTo("notice@example.com")
        assertThatThrownBy {
            jdbc.update(
                "UPDATE account_notification_email_settings SET alternate_email=NULL, recipient_type='ALTERNATE_EMAIL' WHERE account_id=?",
                accountId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `only one latest challenge is allowed per account and bounded values are enforced`() {
        val accountId = insertAccount("challenge@example.com")
        insertChallenge(accountId, UUID.randomUUID(), failedAttemptCount = 0, requestedAt = NOW, expiresAt = NOW.plusMinutes(3))

        assertThatThrownBy {
            insertChallenge(accountId, UUID.randomUUID(), failedAttemptCount = 0, requestedAt = NOW, expiresAt = NOW.plusMinutes(3))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE notification_email_verification_challenges SET failed_attempt_count=6 WHERE account_id=?",
                accountId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE notification_email_verification_challenges SET expires_at=requested_at WHERE account_id=?",
                accountId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private fun insertChallenge(
        accountId: Long,
        id: UUID,
        failedAttemptCount: Int,
        requestedAt: OffsetDateTime,
        expiresAt: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO notification_email_verification_challenges
                (id, account_id, target_email, code_digest, failed_attempt_count, requested_at, expires_at, updated_at)
            VALUES (?, ?, 'alternate@example.com', ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            accountId,
            DIGEST,
            failedAttemptCount,
            requestedAt,
            expiresAt,
            requestedAt,
        )
    }

    private fun migrateToV97() {
        Flyway
            .configure()
            .dataSource(jdbc.dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("97"))
            .load()
            .migrate()
    }

    private companion object {
        const val DIGEST = "A234567890123456789012345678901234567890123"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-30T10:00:00+09:00")
    }
}
