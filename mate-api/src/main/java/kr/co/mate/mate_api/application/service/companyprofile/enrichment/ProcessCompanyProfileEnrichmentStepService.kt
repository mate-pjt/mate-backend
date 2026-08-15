package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import io.micrometer.core.instrument.Timer
import kr.co.mate.mate_api.application.port.input.companyprofile.ProcessCompanyProfileEnrichmentStepUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.UUID

/** 한 tick에서 recovery 또는 claim/prepare/fenced-complete 한 건만 조정한다. */
@Service
class ProcessCompanyProfileEnrichmentStepService(
    private val transactionService: CompleteCompanyProfileEnrichmentStepService,
    private val registry: CompanyProfileEnrichmentStepExecutorRegistry,
    private val metrics: CompanyProfileWorkerMetrics,
) : ProcessCompanyProfileEnrichmentStepUseCase {
    private val workerId: UUID = UUID.randomUUID()

    override fun processNext(): Boolean {
        val sample = metrics.start()
        val recovery = transactionService.recoverOneExpiredWithResult()
        if (recovery != null) {
            val durationMillis =
                metrics.recordEnrichmentStep(
                    sample,
                    recovery.stepType,
                    recovery.status,
                    CompanyProfileEnrichmentMetricOutcome.RECOVERED,
                    recovery.attemptCount,
                )
            AppLog.info(
                log,
                "COMPANY_PROFILE_ENRICHMENT_STEP_RECOVERED",
                "runId=${recovery.runId}, stepId=${recovery.stepId}, stepType=${recovery.stepType}, " +
                    "status=${recovery.status}, attempt=${recovery.attemptCount}, durationMs=$durationMillis",
            )
            return true
        }
        val claim = transactionService.claimNext(workerId) ?: return false
        return try {
            val prepared = registry.required(claim.type).prepare(claim)
            val result = transactionService.completeWithResult(claim, prepared)
            recordResult(sample, claim, result, CompanyProfileEnrichmentMetricOutcome.APPLIED, logCompletion = true)
            true
        } catch (exception: RuntimeException) {
            val result = transactionService.failAfterExceptionWithResult(claim)
            val durationMillis =
                recordResult(sample, claim, result, CompanyProfileEnrichmentMetricOutcome.EXCEPTION, logCompletion = false)
            AppLog.warn(
                log,
                "COMPANY_PROFILE_ENRICHMENT_STEP_ATTEMPT_FAILED",
                "runId=${claim.runId}, stepId=${claim.stepId}, stepType=${claim.type}, attempt=${claim.attemptCount}, " +
                    "durationMs=$durationMillis, exceptionType=${exception.javaClass.simpleName}",
            )
            true
        }
    }

    private fun recordResult(
        sample: Timer.Sample,
        claim: CompanyProfileEnrichmentStepClaim,
        result: CompanyProfileEnrichmentStepCommitResult,
        appliedOutcome: CompanyProfileEnrichmentMetricOutcome,
        logCompletion: Boolean,
    ): Long {
        val status = (result as? CompanyProfileEnrichmentStepCommitResult.Applied)?.status
        val outcome =
            if (result is CompanyProfileEnrichmentStepCommitResult.Discarded) {
                CompanyProfileEnrichmentMetricOutcome.DISCARDED
            } else {
                appliedOutcome
            }
        val durationMillis = metrics.recordEnrichmentStep(sample, claim.type, status, outcome, claim.attemptCount)
        if (logCompletion) {
            AppLog.info(
                log,
                "COMPANY_PROFILE_ENRICHMENT_STEP_PROCESSED",
                "runId=${claim.runId}, stepId=${claim.stepId}, stepType=${claim.type}, status=${status ?: "NONE"}, " +
                    "outcome=${outcome.tagValue}, attempt=${claim.attemptCount}, durationMs=$durationMillis",
            )
        }
        return durationMillis
    }

    private companion object {
        val log = LoggerFactory.getLogger(ProcessCompanyProfileEnrichmentStepService::class.java)
    }
}
