package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.out.companyprofile.BindReusableProcurementPerformanceObservationsCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformanceCursorPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformanceFreshOutcome
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformancePeriodCandidate
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformancePeriodReservation
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformanceResultPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentRunPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumber
import kr.co.mate.mate_api.application.port.out.companyprofile.CompletedProcurementPerformanceReusePort
import kr.co.mate.mate_api.application.port.out.companyprofile.FindReusableProcurementPerformanceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementPerformanceResult
import kr.co.mate.mate_api.application.port.out.companyprofile.RecordCompanyProcurementPerformancePeriodCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.RenewCompanyProfileEnrichmentStepLeaseCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.ReserveCompanyProcurementPerformancePeriodCommand
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriodType
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePolicy
import kr.co.mate.mate_api.global.config.properties.CompanyProfileEnrichmentWorkerProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** period 초기화·lease 갱신·결과 기록을 각각 독립된 짧은 transaction으로 소유한다. */
@Service
class PublicProcurementPerformancePeriodTransactionService(
    private val runPort: CompanyProfileEnrichmentRunPersistencePort,
    private val stepPort: CompanyProfileEnrichmentStepPersistencePort,
    private val cursorPort: CompanyProcurementPerformanceCursorPersistencePort,
    private val resultPort: CompanyProcurementPerformanceResultPersistencePort,
    private val reusePort: CompletedProcurementPerformanceReusePort,
    private val workerProperties: CompanyProfileEnrichmentWorkerProperties,
    private val clock: Clock,
) {
    /** persisted run 생성시각으로 여섯 cursor를 만들고 exact 완료연도 cache를 연결한다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun initializeAndReuse(
        claim: CompanyProfileEnrichmentStepClaim,
        businessNumber: CompanyProfileEnrichmentTargetBusinessNumber,
    ): Boolean {
        val now = OffsetDateTime.now(clock)
        val run = runPort.findByIdForUpdate(claim.runId) ?: return false
        if (run.status !in ACTIVE_RUN_STATUSES) return false
        stepPort.findClaimedForUpdate(claim, now) ?: return false
        val periods = PublicProcurementPerformancePolicy.periods(run.createdAt)
        cursorPort.insertMissingPeriods(claim.runId, claim.stepId, periods, now)
        val reusable =
            reusePort.findReusable(
                FindReusableProcurementPerformanceCommand(
                    claim = claim,
                    businessNumber = businessNumber,
                    completedPeriods = periods.filter { it.type == PublicProcurementPerformancePeriodType.COMPLETED_YEAR },
                ),
            )
        resultPort.bindReusableObservations(
            BindReusableProcurementPerformanceObservationsCommand(
                stepId = claim.stepId,
                parentAttemptNo = claim.attemptCount,
                observations = reusable,
                now = now,
            ),
        )
        return true
    }

    /** permit을 기다릴 필요가 있는 첫 fresh period 후보만 조회한다. */
    @Transactional(readOnly = true)
    fun findNextCandidate(claim: CompanyProfileEnrichmentStepClaim): CompanyProcurementPerformancePeriodCandidate? =
        cursorPort.findNextCallable(claim.stepId, claim.attemptCount)

    /** permit 획득 직후 claim lease와 candidate version을 함께 CAS하고 외부 호출 권한을 반환한다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun renewAndReserve(
        claim: CompanyProfileEnrichmentStepClaim,
        candidate: CompanyProcurementPerformancePeriodCandidate,
    ): CompanyProcurementPerformancePeriodReservation? {
        val now = OffsetDateTime.now(clock)
        val run = runPort.findByIdForUpdate(claim.runId) ?: return null
        if (run.status !in ACTIVE_RUN_STATUSES) return null
        stepPort.findClaimedForUpdate(claim, now) ?: return null
        val requestedLeaseUntil = now.plus(workerProperties.leaseDuration)
        val storedLeaseUntil =
            stepPort.renewClaimLease(
                RenewCompanyProfileEnrichmentStepLeaseCommand(
                    stepId = claim.stepId,
                    runId = claim.runId,
                    attemptCount = claim.attemptCount,
                    leaseOwner = claim.leaseOwner,
                    renewedAt = now,
                    leaseUntil = requestedLeaseUntil,
                ),
            ) ?: return null
        return cursorPort.reserveForHttp(
            ReserveCompanyProcurementPerformancePeriodCommand(
                periodId = candidate.id,
                stepId = claim.stepId,
                expectedVersion = candidate.version,
                parentAttemptNo = claim.attemptCount,
                leaseUntil = storedLeaseUntil,
                now = now,
            ),
        )
    }

    /** HTTP 뒤 fresh Clock으로 claim fence를 재검사하고 한 period 결과만 독립 commit한다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun record(
        claim: CompanyProfileEnrichmentStepClaim,
        reservation: CompanyProcurementPerformancePeriodReservation,
        result: PublicProcurementPerformanceResult,
    ): Boolean {
        val now = OffsetDateTime.now(clock)
        val run = runPort.findByIdForUpdate(claim.runId) ?: return false
        if (run.status !in ACTIVE_RUN_STATUSES) return false
        stepPort.findClaimedForUpdate(claim, now) ?: return false
        return resultPort.recordFreshResult(
            RecordCompanyProcurementPerformancePeriodCommand(
                reservation = reservation,
                runId = claim.runId,
                stepId = claim.stepId,
                companyId = claim.companyId,
                outcome = result.toFreshOutcome(),
                now = now,
            ),
        )
    }

    private fun PublicProcurementPerformanceResult.toFreshOutcome(): CompanyProcurementPerformanceFreshOutcome =
        when (this) {
            is PublicProcurementPerformanceResult.Found -> CompanyProcurementPerformanceFreshOutcome.Success(value)
            is PublicProcurementPerformanceResult.NoData -> CompanyProcurementPerformanceFreshOutcome.NoData(checkedAt)
            is PublicProcurementPerformanceResult.IdentityMismatch ->
                CompanyProcurementPerformanceFreshOutcome.IdentityMismatch(
                    resolvedAt = checkedAt,
                    failureCategory = PublicProcurementPerformancePolicy.IDENTITY_MISMATCH_CATEGORY,
                )

            is PublicProcurementPerformanceResult.ProviderFailure ->
                CompanyProcurementPerformanceFreshOutcome.Failure(
                    resolvedAt = checkedAt,
                    retryable = category.retryable,
                    failureCategory = category.name,
                )
        }

    private companion object {
        val ACTIVE_RUN_STATUSES = setOf(CompanyProfileEnrichmentRunStatus.PENDING, CompanyProfileEnrichmentRunStatus.RUNNING)
    }
}
