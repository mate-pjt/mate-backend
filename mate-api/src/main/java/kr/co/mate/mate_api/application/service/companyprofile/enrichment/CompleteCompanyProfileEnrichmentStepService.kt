package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.out.companyprofile.ClaimCompanyProfileEnrichmentStepCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentLeaseFenceMode
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentRunPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentRunTargetPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompleteCompanyProfileEnrichmentStepCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.FailCompanyProfileEnrichmentStepCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyProfileEnrichmentRunProgressCommand
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentPolicy
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.global.config.properties.CompanyProfileEnrichmentWorkerProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** run→step lock 순서로 claim/recovery/completion과 exact progress 집계를 원자 처리한다. */
@Service
class CompleteCompanyProfileEnrichmentStepService(
    private val runPort: CompanyProfileEnrichmentRunPersistencePort,
    private val runTargetPort: CompanyProfileEnrichmentRunTargetPort,
    private val stepPort: CompanyProfileEnrichmentStepPersistencePort,
    private val registry: CompanyProfileEnrichmentStepExecutorRegistry,
    private val properties: CompanyProfileEnrichmentWorkerProperties,
    private val clock: Clock,
) {
    /** 만료 PROCESSING 한 건을 attempt 1..3 retry 또는 attempt 4 terminal로 회수한다. */
    @Transactional
    fun recoverOneExpired(): Boolean = recoverOneExpiredWithResult() != null

    /** 기존 recovery 동작과 함께 관측 가능한 source·attempt·결과 상태를 반환한다. */
    @Transactional
    fun recoverOneExpiredWithResult(): CompanyProfileEnrichmentStepRecoveryResult? {
        val now = OffsetDateTime.now(clock)
        val runId = stepPort.lockRunWithExpiredStep(now) ?: return null
        val run = runPort.findByIdForUpdate(runId) ?: return null
        if (run.status !in ACTIVE_RUN_STATUSES) return null
        val step = stepPort.findExpiredStepForUpdate(runId, now) ?: return null
        val recoveredStatus =
            if (step.attemptCount < CompanyProfileEnrichmentPolicy.MAX_ATTEMPTS) {
                stepPort.markTransientFailure(
                    FailCompanyProfileEnrichmentStepCommand(
                        stepId = step.id,
                        runId = runId,
                        attemptCount = step.attemptCount,
                        leaseOwner = null,
                        failedAt = now,
                        nextAttemptAt = requireNotNull(CompanyProfileEnrichmentPolicy.nextAttemptAt(step.attemptCount, now)),
                        failureCategory = CompanyProfileEnrichmentPolicy.PROCESSING_TIMEOUT_FAILURE_CATEGORY,
                    ),
                )
                CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE
            } else {
                val claim =
                    CompanyProfileEnrichmentStepClaim(
                        stepId = step.id,
                        runId = runId,
                        type = step.type,
                        attemptCount = step.attemptCount,
                        leaseOwner = requireNotNull(step.leaseOwner),
                        triggerType = run.triggerType,
                        accountBusinessConnectionId = run.accountBusinessConnectionId,
                        companyId = run.companyId,
                    )
                val recovered = registry.find(step.type)?.recoverExpiredWithinFence(claim, now)?.execution
                val execution =
                    recovered
                        ?: CompanyProfileEnrichmentStepExecution(
                            status = CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
                            failureCategory = CompanyProfileEnrichmentPolicy.PROCESSING_TIMEOUT_FAILURE_CATEGORY,
                        )
                stepPort.markTerminal(
                    CompleteCompanyProfileEnrichmentStepCommand(
                        stepId = step.id,
                        runId = runId,
                        attemptCount = step.attemptCount,
                        leaseOwner = requireNotNull(step.leaseOwner),
                        status = execution.status,
                        reportSnapshotId = execution.reportSnapshotId,
                        failureCategory = execution.failureCategory,
                        completedAt = now,
                        leaseFenceMode = CompanyProfileEnrichmentLeaseFenceMode.EXPIRED,
                    ),
                )
                execution.status
            }
        aggregateRun(runId, now)
        return CompanyProfileEnrichmentStepRecoveryResult(runId, step.id, step.type, step.attemptCount, recoveredStatus)
    }

    /** due step 한 건만 claim하고 첫 claim이면 run을 RUNNING으로 시작한다. */
    @Transactional
    fun claimNext(workerId: UUID): CompanyProfileEnrichmentStepClaim? {
        val now = OffsetDateTime.now(clock)
        val runId = stepPort.lockRunWithDueStep(now, registry.supportedTypes) ?: return null
        val run = runPort.findByIdForUpdate(runId) ?: return null
        val claim =
            stepPort.claimDueStep(
                ClaimCompanyProfileEnrichmentStepCommand(
                    runId = runId,
                    supportedTypes = registry.supportedTypes,
                    leaseOwner = workerId,
                    claimedAt = now,
                    leaseUntil = now.plus(properties.leaseDuration),
                ),
            ) ?: return null
        if (run.status == CompanyProfileEnrichmentRunStatus.PENDING && !runPort.markRunning(runId, now)) {
            throw IllegalStateException("Company profile enrichment run start CAS failed")
        }
        return claim
    }

    /** late/cancelled claim은 apply 전에 버리고 유효 fence에서만 DB apply와 terminal 전이를 수행한다. */
    @Transactional
    fun complete(
        claim: CompanyProfileEnrichmentStepClaim,
        prepared: CompanyProfileEnrichmentStepPreparation,
    ): Boolean = completeWithResult(claim, prepared) is CompanyProfileEnrichmentStepCommitResult.Applied

    /** 기존 fenced completion을 수행하고 worker 계측에 필요한 실제 저장 결과만 반환한다. */
    @Transactional
    fun completeWithResult(
        claim: CompanyProfileEnrichmentStepClaim,
        prepared: CompanyProfileEnrichmentStepPreparation,
    ): CompanyProfileEnrichmentStepCommitResult {
        val fenceCheckedAt = OffsetDateTime.now(clock)
        if (claim.triggerType == CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH) {
            val companyId = claim.companyId ?: return CompanyProfileEnrichmentStepCommitResult.Discarded
            // 관리자 조회 결과는 회사 번호를 먼저 고정한 뒤 작업과 단계를 확인해 번호 정정과 같은 순서로 잠근다.
            runTargetPort.lockBusinessNumber(companyId) ?: return CompanyProfileEnrichmentStepCommitResult.Discarded
        }
        val run = runPort.findByIdForUpdate(claim.runId) ?: return CompanyProfileEnrichmentStepCommitResult.Discarded
        if (run.status !in ACTIVE_RUN_STATUSES) return CompanyProfileEnrichmentStepCommitResult.Discarded
        stepPort.findClaimedForUpdate(claim, fenceCheckedAt) ?: return CompanyProfileEnrichmentStepCommitResult.Discarded
        val applied = registry.required(claim.type).applyWithinFence(claim, prepared)
        val now = OffsetDateTime.now(clock)
        val persistedStatus = persistExecution(claim, applied, now)
        aggregateRun(claim.runId, now)
        return CompanyProfileEnrichmentStepCommitResult.Applied(persistedStatus)
    }

    /** 준비/apply 예외 뒤 별도 transaction에서 안전한 retry 또는 attempt 4 terminal을 기록한다. */
    @Transactional
    fun failAfterException(claim: CompanyProfileEnrichmentStepClaim): Boolean =
        failAfterExceptionWithResult(claim) is CompanyProfileEnrichmentStepCommitResult.Applied

    /** 예외 후 retry/terminal 반영 여부와 실제 저장 상태를 worker에 반환한다. */
    @Transactional
    fun failAfterExceptionWithResult(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentStepCommitResult {
        val fenceCheckedAt = OffsetDateTime.now(clock)
        val run = runPort.findByIdForUpdate(claim.runId) ?: return CompanyProfileEnrichmentStepCommitResult.Discarded
        if (run.status !in ACTIVE_RUN_STATUSES) return CompanyProfileEnrichmentStepCommitResult.Discarded
        stepPort.findClaimedForUpdate(claim, fenceCheckedAt) ?: return CompanyProfileEnrichmentStepCommitResult.Discarded
        val now = fenceCheckedAt
        val execution =
            if (claim.attemptCount < CompanyProfileEnrichmentPolicy.MAX_ATTEMPTS) {
                CompanyProfileEnrichmentStepExecution(
                    CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE,
                    failureCategory = EXECUTION_FAILURE_CATEGORY,
                )
            } else {
                CompanyProfileEnrichmentStepExecution(
                    CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
                    failureCategory = EXECUTION_FAILURE_CATEGORY,
                )
            }
        val persistedStatus = persistExecution(claim, execution, now)
        aggregateRun(claim.runId, now)
        return CompanyProfileEnrichmentStepCommitResult.Applied(persistedStatus)
    }

    private fun persistExecution(
        claim: CompanyProfileEnrichmentStepClaim,
        execution: CompanyProfileEnrichmentStepExecution,
        now: OffsetDateTime,
    ): CompanyProfileEnrichmentStepStatus {
        if (execution.status == CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE &&
            claim.attemptCount < CompanyProfileEnrichmentPolicy.MAX_ATTEMPTS
        ) {
            stepPort.markTransientFailure(
                FailCompanyProfileEnrichmentStepCommand(
                    stepId = claim.stepId,
                    runId = claim.runId,
                    attemptCount = claim.attemptCount,
                    leaseOwner = claim.leaseOwner,
                    failedAt = now,
                    nextAttemptAt = requireNotNull(CompanyProfileEnrichmentPolicy.nextAttemptAt(claim.attemptCount, now)),
                    failureCategory = requireNotNull(execution.failureCategory),
                ),
            )
            return CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE
        }
        val terminalStatus =
            if (execution.status == CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE) {
                CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE
            } else {
                execution.status
            }
        stepPort.markTerminal(
            CompleteCompanyProfileEnrichmentStepCommand(
                stepId = claim.stepId,
                runId = claim.runId,
                attemptCount = claim.attemptCount,
                leaseOwner = claim.leaseOwner,
                status = terminalStatus,
                reportSnapshotId = execution.reportSnapshotId,
                failureCategory = execution.failureCategory,
                completedAt = now,
                leaseFenceMode = CompanyProfileEnrichmentLeaseFenceMode.ACTIVE,
            ),
        )
        return terminalStatus
    }

    private fun aggregateRun(
        runId: UUID,
        now: OffsetDateTime,
    ) {
        val statuses = stepPort.findStatuses(runId)
        val completedSteps = CompanyProfileEnrichmentPolicy.completedSteps(statuses)
        val status = CompanyProfileEnrichmentPolicy.aggregateRunStatus(statuses)
        runPort.updateProgress(
            UpdateCompanyProfileEnrichmentRunProgressCommand(
                runId = runId,
                expectedStatuses = ACTIVE_RUN_STATUSES,
                status = status,
                completedSteps = completedSteps,
                now = now,
            ),
        )
    }

    private companion object {
        const val EXECUTION_FAILURE_CATEGORY = "STEP_EXECUTION_FAILED"
        val ACTIVE_RUN_STATUSES = setOf(CompanyProfileEnrichmentRunStatus.PENDING, CompanyProfileEnrichmentRunStatus.RUNNING)
    }
}
