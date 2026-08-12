package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.out.auth.AuthCleanupPort
import kr.co.mate.mate_api.application.port.out.auth.command.AuthCleanupBatchCommand
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime

class AuthCleanupTransactionServiceTest {
    private val cleanupPort = mock(AuthCleanupPort::class.java)
    private val service = AuthCleanupTransactionService(cleanupPort)

    @Test
    fun `application transaction owns the approved cleanup order and assembles every count`() {
        `when`(cleanupPort.failStalePending(COMMAND)).thenReturn(1)
        `when`(cleanupPort.expireSentChallenges(COMMAND)).thenReturn(2)
        `when`(cleanupPort.revokeExpiredSessions(COMMAND)).thenReturn(3)
        `when`(cleanupPort.deleteRetainedGrants(COMMAND)).thenReturn(4)
        `when`(cleanupPort.deleteRetainedChallenges(COMMAND)).thenReturn(5)
        `when`(cleanupPort.deleteRetainedCounters(COMMAND)).thenReturn(6)
        `when`(cleanupPort.deleteRetainedSessions(COMMAND)).thenReturn(7)

        val result = service.cleanupBatch(COMMAND)

        assertThat(result.stalePendingFailed).isEqualTo(1)
        assertThat(result.expiredChallenges).isEqualTo(2)
        assertThat(result.expiredSessionsRevoked).isEqualTo(3)
        assertThat(result.grantsDeleted).isEqualTo(4)
        assertThat(result.challengesDeleted).isEqualTo(5)
        assertThat(result.countersDeleted).isEqualTo(6)
        assertThat(result.sessionsDeleted).isEqualTo(7)
        inOrder(cleanupPort).apply {
            verify(cleanupPort).failStalePending(COMMAND)
            verify(cleanupPort).expireSentChallenges(COMMAND)
            verify(cleanupPort).revokeExpiredSessions(COMMAND)
            verify(cleanupPort).deleteRetainedGrants(COMMAND)
            verify(cleanupPort).deleteRetainedChallenges(COMMAND)
            verify(cleanupPort).deleteRetainedCounters(COMMAND)
            verify(cleanupPort).deleteRetainedSessions(COMMAND)
        }
    }

    private companion object {
        private val NOW = OffsetDateTime.parse("2026-08-10T12:00:00Z")
        private val COMMAND = AuthCleanupBatchCommand(NOW, NOW, NOW, NOW, NOW, 100)
    }
}
