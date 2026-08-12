package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.command.AuthCleanupBatchCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AuthCleanupBatchResult
import kr.co.mate.mate_api.global.config.properties.AuthenticationCleanupProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class AuthCleanupServiceTest {
    private val transactions = mock(AuthCleanupTransactionService::class.java)
    private val audit = mock(AuthenticationAuditPort::class.java)

    @Test
    fun `repeats while any task reaches batch size and accumulates committed results`() {
        `when`(transactions.cleanupBatch(anyCleanupCommand())).thenReturn(
            batch(stalePending = 2),
            batch(challengesDeleted = 1),
        )
        val service = AuthCleanupService(transactions, properties(batchSize = 2, maxBatches = 5), fixedClock(), audit)

        val result = service.cleanup()

        assertThat(result.executedBatches).isEqualTo(2)
        assertThat(result.maxBatchesReached).isFalse()
        assertThat(result.stalePendingFailed).isEqualTo(2)
        assertThat(result.challengesDeleted).isEqualTo(1)
        verify(transactions, org.mockito.Mockito.times(2)).cleanupBatch(anyCleanupCommand())
        verify(audit).record(AuthenticationAuditEvent.CleanupCompleted(result))
    }

    @Test
    fun `max batch exhaustion is a successful result with backlog marker`() {
        `when`(transactions.cleanupBatch(anyCleanupCommand())).thenReturn(batch(stalePending = 1))
        val service = AuthCleanupService(transactions, properties(batchSize = 1, maxBatches = 2), fixedClock())

        val result = service.cleanup()

        assertThat(result.executedBatches).isEqualTo(2)
        assertThat(result.maxBatchesReached).isTrue()
        assertThat(result.stalePendingFailed).isEqualTo(2)
    }

    @Test
    fun `scheduler failure type is delegated to the safe audit boundary`() {
        val service = AuthCleanupService(transactions, properties(batchSize = 2, maxBatches = 5), fixedClock(), audit)

        service.recordFailure("IllegalStateException")

        verify(audit).record(AuthenticationAuditEvent.CleanupFailed("IllegalStateException"))
    }

    @Test
    fun `multiple batches reuse one clock snapshot and identical retention cutoffs`() {
        val clock = CountingClock(Instant.parse("2026-08-10T12:00:00Z"))
        val commands = mutableListOf<AuthCleanupBatchCommand>()
        `when`(transactions.cleanupBatch(anyCleanupCommand())).thenAnswer { invocation ->
            commands += invocation.getArgument<AuthCleanupBatchCommand>(0)
            if (commands.size == 1) batch(stalePending = 2) else AuthCleanupBatchResult.ZERO
        }
        val service = AuthCleanupService(transactions, properties(batchSize = 2, maxBatches = 5), clock)

        service.cleanup()

        val expectedNow = OffsetDateTime.parse("2026-08-10T12:00:00Z")
        val expected =
            AuthCleanupBatchCommand(
                now = expectedNow,
                pendingSendCutoff = expectedNow.minusMinutes(15),
                challengeRetentionCutoff = expectedNow.minusDays(7),
                counterRetentionCutoff = expectedNow.minusHours(48),
                sessionRetentionCutoff = expectedNow.minusDays(365),
                batchSize = 2,
            )
        assertThat(clock.instantCalls).isEqualTo(1)
        assertThat(commands).containsExactly(expected, expected)
    }

    private fun properties(
        batchSize: Int,
        maxBatches: Int,
    ) = AuthenticationCleanupProperties(
        cron = "0 0 4 * * *",
        zone = "UTC",
        batchSize = batchSize,
        maxBatchesPerRun = maxBatches,
        pendingSendTimeout = Duration.ofMinutes(15),
        challengeRetention = Duration.ofDays(7),
        counterRetention = Duration.ofHours(48),
        sessionRetention = Duration.ofDays(365),
        lockAtLeastFor = Duration.ofSeconds(5),
        lockAtMostFor = Duration.ofMinutes(30),
    )

    private fun batch(
        stalePending: Int = 0,
        challengesDeleted: Int = 0,
    ) = AuthCleanupBatchResult(stalePending, 0, 0, 0, challengesDeleted, 0, 0)

    private fun fixedClock(): Clock = Clock.fixed(Instant.parse("2026-08-10T12:00:00Z"), ZoneOffset.UTC)

    private fun anyCleanupCommand(): AuthCleanupBatchCommand {
        org.mockito.ArgumentMatchers.any<AuthCleanupBatchCommand>()
        val now = java.time.OffsetDateTime.parse("2026-08-10T12:00:00Z")
        return AuthCleanupBatchCommand(now, now, now, now, now, 1)
    }
}

private class CountingClock(
    private val current: Instant,
    private val currentZone: ZoneId = ZoneOffset.UTC,
) : Clock() {
    var instantCalls: Int = 0
        private set

    override fun getZone(): ZoneId = currentZone

    override fun withZone(zone: ZoneId): Clock = Clock.fixed(current, zone)

    override fun instant(): Instant {
        instantCalls += 1
        return current
    }
}
