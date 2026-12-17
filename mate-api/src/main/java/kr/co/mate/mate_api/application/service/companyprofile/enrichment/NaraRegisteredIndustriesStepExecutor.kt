package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.SignupBusinessStatusWritePort
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import org.springframework.stereotype.Component

/** NARA_REGISTERED_INDUSTRIES의 외부 준비와 fenced DB apply를 분리해 연결하는 strategy다. */
@Component
class NaraRegisteredIndustriesStepExecutor(
    private val prepareService: PrepareNaraRegisteredIndustriesStepService,
    private val applyService: ApplyNaraRegisteredIndustriesStepService,
    private val statusWritePort: SignupBusinessStatusWritePort,
) : CompanyProfileEnrichmentStepExecutor {
    override val type: CompanyProfileEnrichmentStepType = CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES

    override fun prepare(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentStepPreparation = prepareService.prepare(claim)

    override fun applyWithinFence(
        claim: CompanyProfileEnrichmentStepClaim,
        preparation: CompanyProfileEnrichmentStepPreparation,
    ): CompanyProfileEnrichmentStepExecution {
        val profile =
            if (preparation is SignupBusinessStatusPreparation) {
                statusWritePort.saveBusinessStatus(claim.runId, preparation.status)
                preparation.profile
            } else {
                preparation
            }
        return if (profile is NaraRegisteredIndustriesPreparation) {
            applyService.apply(claim, profile)
        } else {
            profile.requireExecution()
        }
    }
}
