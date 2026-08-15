package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 공공조달 공사실적의 외부 period 수집과 common fenced cursor 집계를 연결하는 strategy다. */
@Component
class PublicProcurementPerformanceStepExecutor(
    private val prepareService: PreparePublicProcurementPerformanceStepService,
    private val finalizer: FinalizePublicProcurementPerformanceStepService,
) : CompanyProfileEnrichmentStepExecutor {
    override val type: CompanyProfileEnrichmentStepType =
        CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE

    override fun prepare(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentStepPreparation = prepareService.prepare(claim)

    override fun applyWithinFence(
        claim: CompanyProfileEnrichmentStepClaim,
        preparation: CompanyProfileEnrichmentStepPreparation,
    ): CompanyProfileEnrichmentStepExecution =
        if (preparation === PublicProcurementPerformancePreparation) {
            finalizer.finalize(claim)
        } else {
            preparation.requireExecution()
        }

    override fun recoverExpiredWithinFence(
        claim: CompanyProfileEnrichmentStepClaim,
        expiredAt: OffsetDateTime,
    ): ExpiredCompanyProfileEnrichmentStepRecoveryResult = finalizer.recoverExpired(claim, expiredAt)
}
