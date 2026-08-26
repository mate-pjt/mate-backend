package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.ClaimCompanyMergeCleanupCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupClaim
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupCompletion
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.RetryCompanyMergeCleanupCommand
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.reset
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class ProcessCompanyMergeCleanupServiceTest {
    private val persistence = mock(CompanyMergeCleanupPersistencePort::class.java)
    private val clock = Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC)

    @Test
    fun `실패 attempt는 claim에서만 증가하고 1 5 15 60분 뒤로 다시 예약한다`() {
        listOf(1L, 5L, 15L, 60L).forEachIndexed { index, delayMinutes ->
            reset(persistence)
            val attemptCount = index + 1
            val claim =
                CompanyMergeCleanupClaim(
                    jobId = 10L,
                    caseId = 20L,
                    sourceCompanyId = 30L,
                    leaseOwner = UUID.randomUUID(),
                    attemptCount = attemptCount,
                    leaseUntil = NOW.plusMinutes(5),
                )
            `when`(persistence.claimNext(anyClaimCommand())).thenReturn(claim)
            `when`(persistence.complete(claim, NOW)).thenThrow(IllegalStateException("test failure"))

            assertThat(ProcessCompanyMergeCleanupService(persistence, clock).processNext()).isTrue()

            val captor = ArgumentCaptor.forClass(RetryCompanyMergeCleanupCommand::class.java)
            verify(persistence).markRetry(captor.capture() ?: retryPlaceholder())
            assertThat(captor.value.attemptCount).isEqualTo(attemptCount)
            assertThat(captor.value.failedAt).isEqualTo(NOW)
            assertThat(captor.value.nextAttemptAt).isEqualTo(NOW.plusMinutes(delayMinutes))
        }
    }

    @Test
    fun `후보가 없으면 멈추고 문서 대기만 재예약하며 완료와 lease 상실은 그대로 종료한다`() {
        `when`(persistence.claimNext(anyClaimCommand())).thenReturn(null)
        assertThat(ProcessCompanyMergeCleanupService(persistence, clock).processNext()).isFalse()

        CompanyMergeCleanupCompletion.entries.forEach { completion ->
            reset(persistence)
            val claim =
                CompanyMergeCleanupClaim(
                    jobId = 10L,
                    caseId = 20L,
                    sourceCompanyId = 30L,
                    leaseOwner = UUID.randomUUID(),
                    attemptCount = 1,
                    leaseUntil = NOW.plusMinutes(5),
                )
            `when`(persistence.claimNext(anyClaimCommand())).thenReturn(claim)
            `when`(persistence.complete(claim, NOW)).thenReturn(completion)

            assertThat(ProcessCompanyMergeCleanupService(persistence, clock).processNext()).isTrue()
            if (completion == CompanyMergeCleanupCompletion.DOCUMENTS_PENDING) {
                verify(persistence).markRetry(anyRetryCommand())
            } else {
                verify(persistence, never()).markRetry(anyRetryCommand())
            }
        }
    }

    private fun anyClaimCommand(): ClaimCompanyMergeCleanupCommand =
        any(ClaimCompanyMergeCleanupCommand::class.java)
            ?: ClaimCompanyMergeCleanupCommand(UUID.randomUUID(), NOW, NOW.plusMinutes(5))

    private fun retryPlaceholder() = RetryCompanyMergeCleanupCommand(0L, UUID.randomUUID(), 1, NOW, NOW.plusMinutes(1))

    private fun anyRetryCommand(): RetryCompanyMergeCleanupCommand = any(RetryCompanyMergeCleanupCommand::class.java) ?: retryPlaceholder()

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}
