package kr.co.mate.mate_api.application.service.companyprofile.projection.job

import kr.co.mate.mate_api.application.port.out.companyprofile.AdvanceCompanyProfileReportProjectionJobCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.ClaimCompanyProfileReportProjectionJobCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionJobStatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.FailCompanyProfileReportProjectionJobCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.RetryCompanyProfileReportProjectionJobCommand
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionJobClaim
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionJobPolicy
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionJobStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionPageResult
import kr.co.mate.mate_api.global.config.properties.CompanyProfileReportProjectionWorkerProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** page orchestrator가 durable job state transaction만 호출하는 내부 seam이다. */
interface CompanyProfileReportProjectionJobTransactions {
    /** 만료 job 한 건을 retry 또는 terminal로 회수한다. */
    fun recoverOneExpired(): Boolean

    /** due job 한 건에 worker lease를 부여한다. */
    fun claimNext(workerId: UUID): CompanyProfileReportProjectionJobClaim?

    /** 유효 lease에서 page 결과를 반영하고 cursor를 전진한다. */
    fun advance(
        claim: CompanyProfileReportProjectionJobClaim,
        page: CompanyProfileReportProjectionPageResult,
    ): Boolean

    /** 유효 lease의 page 예외를 retry 또는 terminal 상태로 기록한다. */
    fun failAttempt(claim: CompanyProfileReportProjectionJobClaim): Boolean
}

/** report job의 claim/recovery/advance/retry/terminal만 짧은 transaction으로 소유한다. */
@Service
class CompanyProfileReportProjectionJobTransactionService(
    private val statePort: CompanyProfileReportProjectionJobStatePort,
    private val properties: CompanyProfileReportProjectionWorkerProperties,
    private val clock: Clock,
) : CompanyProfileReportProjectionJobTransactions {
    /** 만료 page attempt 1..3은 같은 cursor retry, attempt 4는 영구 실패로 회수한다. */
    @Transactional
    override fun recoverOneExpired(): Boolean {
        val now = OffsetDateTime.now(clock)
        val state = statePort.findExpiredForUpdate(now) ?: return false
        if (state.pageAttemptCount < CompanyProfileReportProjectionJobPolicy.MAX_PAGE_ATTEMPTS) {
            statePort.markRetry(
                RetryCompanyProfileReportProjectionJobCommand(
                    jobId = state.id,
                    expectedStatus = CompanyProfileReportProjectionJobStatus.PROCESSING,
                    expectedLeaseOwner = null,
                    expectedLeaseVersion = state.leaseVersion,
                    attemptCount = state.pageAttemptCount,
                    failedAt = now,
                    nextAttemptAt =
                        requireNotNull(CompanyProfileReportProjectionJobPolicy.nextAttemptAt(state.pageAttemptCount, now)),
                    failureCategory = PROCESSING_TIMEOUT_FAILURE,
                ),
            )
        } else {
            statePort.markPermanentFailure(
                FailCompanyProfileReportProjectionJobCommand(
                    jobId = state.id,
                    expectedLeaseOwner = null,
                    expectedLeaseVersion = state.leaseVersion,
                    failedAt = now,
                    failureCategory = PROCESSING_TIMEOUT_FAILURE,
                ),
            )
        }
        return true
    }

    /** due job 한 건만 lease version을 증가시켜 claim한다. */
    @Transactional
    override fun claimNext(workerId: UUID): CompanyProfileReportProjectionJobClaim? {
        val now = OffsetDateTime.now(clock)
        val state = statePort.findDueForUpdate(now) ?: return null
        return statePort.claim(
            ClaimCompanyProfileReportProjectionJobCommand(
                jobId = state.id,
                expectedStatus = state.status,
                leaseOwner = workerId,
                claimedAt = now,
                leaseUntil = now.plus(properties.leaseDuration),
            ),
        )
    }

    /** fence와 cursor가 같은 page 결과만 누적하고 upper bound 도달 시 terminal로 닫는다. */
    @Transactional
    override fun advance(
        claim: CompanyProfileReportProjectionJobClaim,
        page: CompanyProfileReportProjectionPageResult,
    ): Boolean {
        val now = OffsetDateTime.now(clock)
        val state = statePort.findClaimedForUpdate(claim, now) ?: return false
        if (state.cursorCompanyId != claim.cursorCompanyId ||
            page.nextCursorCompanyId !in state.cursorCompanyId..state.targetCompanyIdUpperBound
        ) {
            return false
        }
        val totalFailures = state.failedCompanyCount + page.failedCompanyCount
        val terminalStatus =
            if (page.nextCursorCompanyId == state.targetCompanyIdUpperBound) {
                CompanyProfileReportProjectionJobPolicy.terminalStatus(totalFailures)
            } else {
                null
            }
        statePort.advance(
            AdvanceCompanyProfileReportProjectionJobCommand(
                claim = claim,
                page = page,
                terminalStatus = terminalStatus,
                advancedAt = now,
            ),
        )
        return true
    }

    /** page-level transient failure는 cursor를 움직이지 않고 exact retry 또는 attempt 4 terminal로 기록한다. */
    @Transactional
    override fun failAttempt(claim: CompanyProfileReportProjectionJobClaim): Boolean {
        val now = OffsetDateTime.now(clock)
        statePort.findClaimedForUpdate(claim, now) ?: return false
        if (claim.pageAttemptCount < CompanyProfileReportProjectionJobPolicy.MAX_PAGE_ATTEMPTS) {
            statePort.markRetry(
                RetryCompanyProfileReportProjectionJobCommand(
                    jobId = claim.jobId,
                    expectedStatus = CompanyProfileReportProjectionJobStatus.PROCESSING,
                    expectedLeaseOwner = claim.leaseOwner,
                    expectedLeaseVersion = claim.leaseVersion,
                    attemptCount = claim.pageAttemptCount,
                    failedAt = now,
                    nextAttemptAt =
                        requireNotNull(CompanyProfileReportProjectionJobPolicy.nextAttemptAt(claim.pageAttemptCount, now)),
                    failureCategory = PAGE_EXECUTION_FAILURE,
                ),
            )
        } else {
            statePort.markPermanentFailure(
                FailCompanyProfileReportProjectionJobCommand(
                    jobId = claim.jobId,
                    expectedLeaseOwner = claim.leaseOwner,
                    expectedLeaseVersion = claim.leaseVersion,
                    failedAt = now,
                    failureCategory = PAGE_EXECUTION_FAILURE,
                ),
            )
        }
        return true
    }

    private companion object {
        const val PROCESSING_TIMEOUT_FAILURE = "PROCESSING_TIMEOUT"
        const val PAGE_EXECUTION_FAILURE = "PAGE_EXECUTION_FAILED"
    }
}
