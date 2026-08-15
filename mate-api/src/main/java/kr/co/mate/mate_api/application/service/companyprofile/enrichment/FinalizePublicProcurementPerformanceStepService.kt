package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformanceCursorPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriodStatus
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePolicy
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** common fence transaction 안에서 여섯 cursor 집계와 attempt 4 변환만 수행한다. */
@Service
class FinalizePublicProcurementPerformanceStepService(
    private val cursorPort: CompanyProcurementPerformanceCursorPersistencePort,
    private val clock: Clock,
) {
    /** active claim completion에서 cursor를 집계하고 step execution만 반환한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun finalize(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentStepExecution =
        aggregateWithinFence(claim, OffsetDateTime.now(clock))

    /** attempt 4 expired hook에서 외부 호출 없이 durable cursor만 집계한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun recoverExpired(
        claim: CompanyProfileEnrichmentStepClaim,
        expiredAt: OffsetDateTime,
    ): ExpiredCompanyProfileEnrichmentStepRecoveryResult =
        ExpiredCompanyProfileEnrichmentStepRecoveryResult(aggregateWithinFence(claim, expiredAt))

    private fun aggregateWithinFence(
        claim: CompanyProfileEnrichmentStepClaim,
        now: OffsetDateTime,
    ): CompanyProfileEnrichmentStepExecution {
        val periods = cursorPort.findAllForUpdate(claim.stepId)
        if (periods.size != PublicProcurementPerformancePolicy.PERIOD_COUNT) {
            if (claim.attemptCount == 4) {
                cursorPort.markRetryExhausted(
                    claim.stepId,
                    periods
                        .filter {
                            it.status == PublicProcurementPerformancePeriodStatus.PENDING ||
                                it.status == PublicProcurementPerformancePeriodStatus.TRANSIENT_FAILURE
                        }.map { it.ordinal },
                    now,
                )
            }
            return CompanyProfileEnrichmentStepExecution(
                status = CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
                failureCategory = CURSOR_INCOMPLETE_CATEGORY,
            )
        }
        val aggregation = PublicProcurementPerformancePolicy.aggregate(periods.map { it.status }, claim.attemptCount)
        cursorPort.markRetryExhausted(claim.stepId, aggregation.retryExhaustedOrdinals, now)
        return CompanyProfileEnrichmentStepExecution(
            status = aggregation.status,
            failureCategory = aggregation.failureCategory,
        )
    }

    private companion object {
        const val CURSOR_INCOMPLETE_CATEGORY = "PUBLIC_STATS_CURSOR_INCOMPLETE"
    }
}
