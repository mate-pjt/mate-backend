package kr.co.mate.mate_api.adapter.out.persistence.auth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.AuthRateLimitPort
import kr.co.mate.mate_api.application.port.out.auth.command.AuthRateLimitCounterInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AuthRateLimitCounterUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AuthRateLimitCounterRecord
import kr.co.mate.mate_api.domain.auth.enums.AuthRateLimitScope
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AuthRateLimitPersistenceAdapterTest {
    @Autowired
    private lateinit var port: AuthRateLimitPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE auth_rate_limit_counters")
    }

    @Test
    fun `counter saves queries locks and updates`() {
        val locked =
            TransactionTemplate(transactionManager).execute {
                port.findOrCreateForUpdate(insertCommand())
            } ?: error("counter를 생성할 수 없습니다.")
        assertThat(port.find(AuthRateLimitScope.EMAIL_SEND_HOURLY, "subject-digest")).isEqualTo(locked)

        assertThat(
            port.update(
                AuthRateLimitCounterUpdateCommand(
                    scope = locked.scope,
                    subjectDigest = locked.subjectDigest,
                    windowStartedAt = NOW,
                    expiresAt = NOW.plusHours(1),
                    attemptCount = 2,
                    nextAllowedAt = NOW.plusMinutes(1),
                    updatedAt = NOW.plusSeconds(1),
                ),
            ),
        ).isTrue()
        assertThat(port.find(locked.scope, locked.subjectDigest)?.attemptCount).isEqualTo(2)
    }

    @Test
    fun `concurrent first access creates one counter and both callers lock the same row`() {
        val executor = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)

        try {
            val futures =
                (1..2).map {
                    executor.submit<AuthRateLimitCounterRecord> {
                        start.await()
                        TransactionTemplate(transactionManager).execute {
                            port.findOrCreateForUpdate(insertCommand())
                        } ?: error("counter를 생성할 수 없습니다.")
                    }
                }
            start.countDown()
            val records = futures.map { it.get() }

            assertThat(records).allMatch { it == records.first() }
            assertThat(
                jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_rate_limit_counters", Int::class.java),
            ).isEqualTo(1)
        } finally {
            executor.shutdownNow()
        }
    }

    private fun insertCommand() =
        AuthRateLimitCounterInsertCommand(
            scope = AuthRateLimitScope.EMAIL_SEND_HOURLY,
            subjectDigest = "subject-digest",
            windowStartedAt = NOW,
            expiresAt = NOW.plusHours(1),
            attemptCount = 1,
            nextAllowedAt = null,
            updatedAt = NOW,
        )

    companion object {
        private val NOW = OffsetDateTime.parse("2026-08-09T10:00:00+09:00")
    }
}
