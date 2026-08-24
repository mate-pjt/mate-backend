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
    private val port = mock(AuthCleanupPort::class.java)
    private val service = AuthCleanupTransactionService(port)

    @Test
    fun `one transaction delegates every bounded lifecycle operation and preserves counts`() {
        `when`(port.deleteExpiredPendingOAuth(COMMAND)).thenReturn(1)
        `when`(port.failExpiredClaimedOAuth(COMMAND)).thenReturn(2)
        `when`(port.deleteRetainedOAuth(COMMAND)).thenReturn(3)
        `when`(port.failExpiredSocialSignups(COMMAND)).thenReturn(4)
        `when`(port.deleteRetainedSocialSignups(COMMAND)).thenReturn(5)
        `when`(port.revokeExpiredSessions(COMMAND)).thenReturn(6)
        `when`(port.deleteRetainedSessions(COMMAND)).thenReturn(7)

        val result = service.cleanupBatch(COMMAND)

        assertThat(result.expiredPendingOAuthDeleted).isEqualTo(1)
        assertThat(result.expiredClaimedOAuthFailed).isEqualTo(2)
        assertThat(result.retainedOAuthDeleted).isEqualTo(3)
        assertThat(result.expiredSocialSignupsFailed).isEqualTo(4)
        assertThat(result.retainedSocialSignupsDeleted).isEqualTo(5)
        assertThat(result.expiredSessionsRevoked).isEqualTo(6)
        assertThat(result.sessionsDeleted).isEqualTo(7)
        inOrder(port).apply {
            verify(port).deleteExpiredPendingOAuth(COMMAND)
            verify(port).failExpiredClaimedOAuth(COMMAND)
            verify(port).deleteRetainedOAuth(COMMAND)
            verify(port).failExpiredSocialSignups(COMMAND)
            verify(port).deleteRetainedSocialSignups(COMMAND)
            verify(port).revokeExpiredSessions(COMMAND)
            verify(port).deleteRetainedSessions(COMMAND)
        }
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
        val COMMAND =
            AuthCleanupBatchCommand(
                now = NOW,
                oauthRetentionCutoff = NOW.minusDays(7),
                socialSignupRetentionCutoff = NOW.minusDays(7),
                sessionRetentionCutoff = NOW.minusDays(365),
                batchSize = 500,
            )
    }
}
