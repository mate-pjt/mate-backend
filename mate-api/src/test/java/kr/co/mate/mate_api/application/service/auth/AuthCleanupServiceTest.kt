package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.command.AuthCleanupBatchCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AuthCleanupBatchResult
import kr.co.mate.mate_api.global.config.properties.AuthenticationCleanupProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class AuthCleanupServiceTest {
    private val transactions = mock(AuthCleanupTransactionService::class.java)
    private val auditPort = mock(AuthenticationAuditPort::class.java)
    private val properties =
        AuthenticationCleanupProperties(
            cron = "0 0 4 * * *",
            zone = "UTC",
            batchSize = 2,
            maxBatchesPerRun = 2,
            oauthRetention = Duration.ofDays(7),
            socialSignupRetention = Duration.ofDays(7),
            sessionRetention = Duration.ofDays(365),
            lockAtLeastFor = Duration.ofSeconds(1),
            lockAtMostFor = Duration.ofMinutes(30),
        )
    private val service =
        AuthCleanupService(
            transactions,
            properties,
            Clock.fixed(Instant.parse("2026-08-24T03:00:00Z"), ZoneOffset.UTC),
            auditPort,
        )

    @Test
    fun `cleanup stops after a short batch and records committed totals`() {
        `when`(transactions.cleanupBatch(anyCommand())).thenReturn(AuthCleanupBatchResult(1, 0, 0, 1, 0, 0, 0))

        val result = service.cleanup()

        assertThat(result.executedBatches).isEqualTo(1)
        assertThat(result.maxBatchesReached).isFalse()
        assertThat(result.expiredPendingOAuthDeleted).isEqualTo(1)
        assertThat(result.expiredSocialSignupsFailed).isEqualTo(1)
        verify(auditPort).record(AuthenticationAuditEvent.CleanupCompleted(result))
    }

    @Test
    fun `cleanup stops at configured maximum while a bounded operation still reports backlog`() {
        `when`(transactions.cleanupBatch(anyCommand())).thenReturn(AuthCleanupBatchResult(2, 0, 0, 0, 0, 0, 0))

        val result = service.cleanup()

        assertThat(result.executedBatches).isEqualTo(2)
        assertThat(result.maxBatchesReached).isTrue()
        assertThat(result.expiredPendingOAuthDeleted).isEqualTo(4)
        val command = ArgumentCaptor.forClass(AuthCleanupBatchCommand::class.java)
        verify(transactions, org.mockito.Mockito.times(2)).cleanupBatch(command.capture() ?: FALLBACK_COMMAND)
        assertThat(command.value.batchSize).isEqualTo(2)
    }

    private fun anyCommand(): AuthCleanupBatchCommand {
        any<AuthCleanupBatchCommand>()
        return FALLBACK_COMMAND
    }

    private companion object {
        val FALLBACK_COMMAND =
            AuthCleanupBatchCommand(
                java.time.OffsetDateTime.MIN,
                java.time.OffsetDateTime.MIN,
                java.time.OffsetDateTime.MIN,
                java.time.OffsetDateTime.MIN,
                1,
            )
    }
}
