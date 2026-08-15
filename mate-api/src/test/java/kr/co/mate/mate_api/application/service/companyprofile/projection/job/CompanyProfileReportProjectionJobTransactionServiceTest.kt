package kr.co.mate.mate_api.application.service.companyprofile.projection.job

import kr.co.mate.mate_api.application.port.out.companyprofile.AdvanceCompanyProfileReportProjectionJobCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.ClaimCompanyProfileReportProjectionJobCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionJobState
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionJobStatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.FailCompanyProfileReportProjectionJobCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.RetryCompanyProfileReportProjectionJobCommand
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionJobClaim
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionJobStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionPageResult
import kr.co.mate.mate_api.global.config.properties.CompanyProfileReportProjectionWorkerProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class CompanyProfileReportProjectionJobTransactionServiceTest {
    @Test
    fun `due job claim은 fixed clock lease를 전달하고 job이 없으면 null이다`() {
        val statePort = FakeStatePort(due = state(status = CompanyProfileReportProjectionJobStatus.PENDING))
        val expectedClaim = claim()
        statePort.claimResult = expectedClaim
        val service = service(statePort)

        assertThat(service.claimNext(WORKER_ID)).isEqualTo(expectedClaim)
        assertThat(statePort.claimCommand).isEqualTo(
            ClaimCompanyProfileReportProjectionJobCommand(
                jobId = JOB_ID,
                expectedStatus = CompanyProfileReportProjectionJobStatus.PENDING,
                leaseOwner = WORKER_ID,
                claimedAt = NOW,
                leaseUntil = NOW.plusSeconds(30),
            ),
        )

        assertThat(service(FakeStatePort()).claimNext(WORKER_ID)).isNull()
    }

    @Test
    fun `attempt 2 expired recovery는 cursor를 유지하고 10초 뒤 retry한다`() {
        val statePort = FakeStatePort(expired = state(pageAttemptCount = 2, leaseOwner = WORKER_ID))

        assertThat(service(statePort).recoverOneExpired()).isTrue()

        assertThat(statePort.retryCommand).isEqualTo(
            RetryCompanyProfileReportProjectionJobCommand(
                jobId = JOB_ID,
                expectedStatus = CompanyProfileReportProjectionJobStatus.PROCESSING,
                expectedLeaseOwner = null,
                expectedLeaseVersion = 7L,
                attemptCount = 2,
                failedAt = NOW,
                nextAttemptAt = NOW.plusSeconds(10),
                failureCategory = "PROCESSING_TIMEOUT",
            ),
        )
        assertThat(statePort.permanentFailureCommand).isNull()
    }

    @Test
    fun `attempt 4 expired recovery는 permanent failure로 terminal 처리한다`() {
        val statePort = FakeStatePort(expired = state(pageAttemptCount = 4, leaseOwner = WORKER_ID))

        assertThat(service(statePort).recoverOneExpired()).isTrue()

        assertThat(statePort.permanentFailureCommand).isEqualTo(
            FailCompanyProfileReportProjectionJobCommand(
                jobId = JOB_ID,
                expectedLeaseOwner = null,
                expectedLeaseVersion = 7L,
                failedAt = NOW,
                failureCategory = "PROCESSING_TIMEOUT",
            ),
        )
        assertThat(service(FakeStatePort()).recoverOneExpired()).isFalse()
    }

    @Test
    fun `stale fence와 cursor mismatch는 page advance를 폐기한다`() {
        val page = page(nextCursorCompanyId = 100L)
        assertThat(service(FakeStatePort()).advance(claim(), page)).isFalse()

        val mismatched = FakeStatePort(claimed = state(cursorCompanyId = 11L))
        assertThat(service(mismatched).advance(claim(), page)).isFalse()
        assertThat(mismatched.advanceCommand).isNull()

        val outOfRange = FakeStatePort(claimed = state())
        assertThat(service(outOfRange).advance(claim(), page(nextCursorCompanyId = 101L))).isFalse()
        assertThat(outOfRange.advanceCommand).isNull()
    }

    @Test
    fun `upper bound page advance는 누적 failure를 PARTIALLY_COMPLETED로 저장한다`() {
        val statePort = FakeStatePort(claimed = state(failedCompanyCount = 1))
        val page = page(nextCursorCompanyId = 100L, failedCompanyCount = 1)

        assertThat(service(statePort).advance(claim(), page)).isTrue()

        assertThat(statePort.advanceCommand).isEqualTo(
            AdvanceCompanyProfileReportProjectionJobCommand(
                claim = claim(),
                page = page,
                terminalStatus = CompanyProfileReportProjectionJobStatus.PARTIALLY_COMPLETED,
                advancedAt = NOW,
            ),
        )
    }

    @Test
    fun `page exception은 attempt 1 retry이고 attempt 4 permanent failure다`() {
        val retryPort = FakeStatePort(claimed = state(pageAttemptCount = 1, leaseOwner = WORKER_ID))
        assertThat(service(retryPort).failAttempt(claim(pageAttemptCount = 1))).isTrue()
        assertThat(retryPort.retryCommand?.nextAttemptAt).isEqualTo(NOW.plusSeconds(5))
        assertThat(retryPort.retryCommand?.expectedLeaseOwner).isEqualTo(WORKER_ID)

        val terminalPort = FakeStatePort(claimed = state(pageAttemptCount = 4, leaseOwner = WORKER_ID))
        assertThat(service(terminalPort).failAttempt(claim(pageAttemptCount = 4))).isTrue()
        assertThat(terminalPort.permanentFailureCommand?.failureCategory).isEqualTo("PAGE_EXECUTION_FAILED")

        assertThat(service(FakeStatePort()).failAttempt(claim())).isFalse()
    }

    private fun service(statePort: CompanyProfileReportProjectionJobStatePort) =
        CompanyProfileReportProjectionJobTransactionService(
            statePort,
            CompanyProfileReportProjectionWorkerProperties(),
            Clock.fixed(NOW.toInstant(), ZoneOffset.UTC),
        )

    private fun state(
        status: CompanyProfileReportProjectionJobStatus = CompanyProfileReportProjectionJobStatus.PROCESSING,
        cursorCompanyId: Long = 10L,
        pageAttemptCount: Int = 1,
        leaseOwner: UUID? = null,
        failedCompanyCount: Int = 0,
    ) = CompanyProfileReportProjectionJobState(
        id = JOB_ID,
        snapshotId = SNAPSHOT_ID,
        status = status,
        targetCompanyIdUpperBound = 100L,
        cursorCompanyId = cursorCompanyId,
        pageAttemptCount = pageAttemptCount,
        leaseVersion = 7L,
        leaseOwner = leaseOwner,
        leaseUntil = NOW.minusSeconds(1),
        processedCompanyCount = 3,
        failedCompanyCount = failedCompanyCount,
    )

    private fun claim(pageAttemptCount: Int = 1) =
        CompanyProfileReportProjectionJobClaim(
            jobId = JOB_ID,
            snapshotId = SNAPSHOT_ID,
            targetCompanyIdUpperBound = 100L,
            cursorCompanyId = 10L,
            pageAttemptCount = pageAttemptCount,
            leaseVersion = 7L,
            leaseOwner = WORKER_ID,
            leaseUntil = NOW.plusSeconds(30),
        )

    private fun page(
        nextCursorCompanyId: Long,
        failedCompanyCount: Int = 0,
    ) = CompanyProfileReportProjectionPageResult(
        nextCursorCompanyId = nextCursorCompanyId,
        processedCompanyCount = 2,
        failedCompanyCount = failedCompanyCount,
        failures = emptyList(),
    )

    private class FakeStatePort(
        private val expired: CompanyProfileReportProjectionJobState? = null,
        private val due: CompanyProfileReportProjectionJobState? = null,
        private val claimed: CompanyProfileReportProjectionJobState? = null,
    ) : CompanyProfileReportProjectionJobStatePort {
        var claimResult: CompanyProfileReportProjectionJobClaim? = null
        var claimCommand: ClaimCompanyProfileReportProjectionJobCommand? = null
        var retryCommand: RetryCompanyProfileReportProjectionJobCommand? = null
        var permanentFailureCommand: FailCompanyProfileReportProjectionJobCommand? = null
        var advanceCommand: AdvanceCompanyProfileReportProjectionJobCommand? = null

        override fun findExpiredForUpdate(now: OffsetDateTime): CompanyProfileReportProjectionJobState? = expired

        override fun findDueForUpdate(now: OffsetDateTime): CompanyProfileReportProjectionJobState? = due

        override fun claim(command: ClaimCompanyProfileReportProjectionJobCommand): CompanyProfileReportProjectionJobClaim? {
            claimCommand = command
            return claimResult
        }

        override fun findClaimedForUpdate(
            claim: CompanyProfileReportProjectionJobClaim,
            now: OffsetDateTime,
        ): CompanyProfileReportProjectionJobState? = claimed

        override fun markRetry(command: RetryCompanyProfileReportProjectionJobCommand) {
            retryCommand = command
        }

        override fun markPermanentFailure(command: FailCompanyProfileReportProjectionJobCommand) {
            permanentFailureCommand = command
        }

        override fun advance(command: AdvanceCompanyProfileReportProjectionJobCommand) {
            advanceCommand = command
        }
    }

    private companion object {
        val JOB_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000751")
        val SNAPSHOT_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000752")
        val WORKER_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000753")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T01:00:00Z")
    }
}
