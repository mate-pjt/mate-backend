package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.AuthCleanupPort
import kr.co.mate.mate_api.application.port.out.auth.command.AuthCleanupBatchCommand
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, AuthCleanupTransactionIntegrationTest.CleanupProbeConfiguration::class)
class AuthCleanupTransactionIntegrationTest {
    @Autowired
    private lateinit var transactions: AuthCleanupTransactionService

    @Autowired
    private lateinit var cleanupPort: CleanupProbePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private val lockName = "auth-cleanup-transaction-${UUID.randomUUID()}"

    @BeforeEach
    fun insertProbe() {
        jdbc.update(
            "INSERT INTO shedlock (name, lock_until, locked_at, locked_by) VALUES (?, ?, ?, 'initial')",
            lockName,
            NOW,
            NOW,
        )
        cleanupPort.lockName = lockName
    }

    @AfterEach
    fun deleteProbe() {
        jdbc.update("DELETE FROM shedlock WHERE name = ?", lockName)
    }

    @Test
    fun `later task failure rolls back the current batch but keeps an earlier committed batch`() {
        transactions.cleanupBatch(COMMAND)
        assertThat(lockedBy()).isEqualTo("sessions")

        cleanupPort.failOnLastTask = true

        assertThatThrownBy { transactions.cleanupBatch(COMMAND) }
            .isInstanceOf(IllegalStateException::class.java)
        assertThat(lockedBy()).isEqualTo("sessions")
    }

    private fun lockedBy(): String =
        requireNotNull(jdbc.queryForObject("SELECT locked_by FROM shedlock WHERE name = ?", String::class.java, lockName))

    @TestConfiguration
    class CleanupProbeConfiguration {
        @Bean
        @Primary
        fun cleanupProbePort(jdbc: JdbcTemplate): CleanupProbePort = CleanupProbePort(jdbc)
    }

    /** transaction 경계를 관찰할 수 있도록 승인 순서별 DB 변경을 한 행에 기록하는 테스트 port다. */
    class CleanupProbePort(
        private val jdbc: JdbcTemplate,
    ) : AuthCleanupPort {
        lateinit var lockName: String
        var failOnLastTask: Boolean = false

        override fun failStalePending(command: AuthCleanupBatchCommand): Int = update("pending")

        override fun expireSentChallenges(command: AuthCleanupBatchCommand): Int = update("challenges")

        override fun revokeExpiredSessions(command: AuthCleanupBatchCommand): Int = update("expired-sessions")

        override fun deleteRetainedGrants(command: AuthCleanupBatchCommand): Int = update("grants")

        override fun deleteRetainedChallenges(command: AuthCleanupBatchCommand): Int = update("retained-challenges")

        override fun deleteRetainedCounters(command: AuthCleanupBatchCommand): Int = update("counters")

        override fun deleteRetainedSessions(command: AuthCleanupBatchCommand): Int {
            if (failOnLastTask) throw IllegalStateException("last cleanup task failed")
            return update("sessions")
        }

        private fun update(step: String): Int = jdbc.update("UPDATE shedlock SET locked_by = ? WHERE name = ?", step, lockName)
    }

    private companion object {
        private val NOW = OffsetDateTime.parse("2026-08-10T12:00:00Z")
        private val COMMAND = AuthCleanupBatchCommand(NOW, NOW, NOW, NOW, NOW, 100)
    }
}
