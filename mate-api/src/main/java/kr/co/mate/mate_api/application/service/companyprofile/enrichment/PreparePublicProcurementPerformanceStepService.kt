package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumberPort
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementPerformanceQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementStatisticsPermitPort
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementStatisticsPort
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import org.springframework.stereotype.Service
import java.time.YearMonth

/** target 조회와 최대 여섯 period의 permit·HTTP·독립 저장만 transaction 밖에서 조정한다. */
@Service
class PreparePublicProcurementPerformanceStepService(
    private val targetPort: CompanyProfileEnrichmentTargetBusinessNumberPort,
    private val statisticsPort: PublicProcurementStatisticsPort,
    private val transactionService: PublicProcurementPerformancePeriodTransactionService,
    private val requestLimiter: PublicProcurementStatisticsPermitPort,
) {
    /** cache-only run은 permit을 사용하지 않고 fresh 후보마다 갱신된 fence로 한 번만 호출한다. */
    fun prepare(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentStepPreparation {
        val businessNumber =
            targetPort.findFor(claim)
                ?: return CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.NO_DATA)
        if (!transactionService.initializeAndReuse(claim, businessNumber)) return PublicProcurementPerformancePreparation
        repeat(MAX_PERIODS) {
            val candidate = transactionService.findNextCandidate(claim) ?: return PublicProcurementPerformancePreparation
            requestLimiter.acquire()
            val reservation =
                transactionService.renewAndReserve(claim, candidate)
                    ?: return PublicProcurementPerformancePreparation
            val result =
                statisticsPort.findConstructionPerformance(
                    PublicProcurementPerformanceQuery(
                        businessNumber = businessNumber,
                        periodStart = YearMonth.from(reservation.period.start),
                        periodEnd = YearMonth.from(reservation.period.end),
                    ),
                )
            if (!transactionService.record(claim, reservation, result)) return PublicProcurementPerformancePreparation
        }
        return PublicProcurementPerformancePreparation
    }

    private companion object {
        const val MAX_PERIODS = 6
    }
}

/** durable period cursor를 common fenced completion에서 집계하라는 원문 없는 marker다. */
data object PublicProcurementPerformancePreparation : CompanyProfileEnrichmentStepPreparation
