package kr.co.mate.mate_api.adapter.out.persistence.auth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.command.AuthCleanupBatchCommand
import kr.co.mate.mate_api.application.service.auth.AuthCleanupTransactionService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AuthCleanupSkipLockedIntegrationTest {
    @Autowired
    private lateinit var cleanupTransactions: AuthCleanupTransactionService

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @Test
    fun `locked cleanup candidate is skipped now and processed by the next run`() {
        val id = insertPending()
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val lockFuture =
                executor.submit {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        jdbc.queryForObject(
                            "SELECT id FROM email_verification_challenges WHERE id = ? FOR UPDATE",
                            UUID::class.java,
                            id,
                        )
                        locked.countDown()
                        check(release.await(10, TimeUnit.SECONDS)) { "cleanup row lock release timed out" }
                    }
                }
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue()

            assertThat(cleanupTransactions.cleanupBatch(command()).stalePendingFailed).isZero()

            release.countDown()
            lockFuture.get(10, TimeUnit.SECONDS)
            assertThat(cleanupTransactions.cleanupBatch(command()).stalePendingFailed).isEqualTo(1)
            assertThat(statusOf(id)).isEqualTo("SEND_FAILED")
        } finally {
            release.countDown()
            executor.shutdownNow()
            jdbc.update("DELETE FROM email_verification_challenges WHERE id = ?", id)
        }
    }

    private fun insertPending(): UUID {
        val id = UUID.randomUUID()
        val requestedAt = NOW.minusHours(1)
        jdbc.update(
            """
            INSERT INTO email_verification_challenges (
                id, email, code_digest, status, failed_attempt_count, requested_at,
                sent_at, expires_at, completed_at, created_at, updated_at
            ) VALUES (?, ?, 'digest', 'PENDING_SEND', 0, ?, NULL, NULL, NULL, ?, ?)
            """.trimIndent(),
            id,
            "skip-locked-$id@example.com",
            requestedAt,
            requestedAt,
            requestedAt,
        )
        return id
    }

    private fun command() =
        AuthCleanupBatchCommand(
            now = NOW,
            pendingSendCutoff = NOW.minusMinutes(15),
            challengeRetentionCutoff = NOW.minusDays(7),
            counterRetentionCutoff = NOW.minusHours(48),
            sessionRetentionCutoff = NOW.minusDays(365),
            batchSize = 10,
        )

    private fun statusOf(id: UUID): String =
        requireNotNull(jdbc.queryForObject("SELECT status FROM email_verification_challenges WHERE id = ?", String::class.java, id))

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-10T12:00:00Z")
    }
}
