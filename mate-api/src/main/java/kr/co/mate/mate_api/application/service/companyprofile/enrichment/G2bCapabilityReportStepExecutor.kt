package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileReportProjectionOutcome
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportStepSourcePort
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportStepSourceResult
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import org.springframework.stereotype.Component

/** 최신 authoritative G2B report의 exact 회사 관측을 판정하고 기존 projection을 재사용한다. */
@Component
class G2bCapabilityReportStepExecutor(
    private val sourcePort: ProcurementCompanyReportStepSourcePort,
    private val projectionUseCase: ProjectCompanyProfileFromReportUseCase,
) : CompanyProfileEnrichmentStepExecutor {
    override val type: CompanyProfileEnrichmentStepType = CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT

    override fun prepare(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentStepExecution =
        when (val source = sourcePort.find(claim)) {
            ProcurementCompanyReportStepSourceResult.NoAuthoritativeSnapshot,
            ProcurementCompanyReportStepSourceResult.ExactCompanyAbsent,
            -> CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.NO_DATA)

            is ProcurementCompanyReportStepSourceResult.InvalidSchema ->
                CompanyProfileEnrichmentStepExecution(
                    status = CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
                    failureCategory = source.category,
                )

            is ProcurementCompanyReportStepSourceResult.Usable ->
                CompanyProfileEnrichmentStepExecution(
                    status = CompanyProfileEnrichmentStepStatus.SUCCESS,
                    reportSnapshotId = source.snapshotId,
                )
        }

    override fun applyWithinFence(
        claim: CompanyProfileEnrichmentStepClaim,
        preparation: CompanyProfileEnrichmentStepPreparation,
    ): CompanyProfileEnrichmentStepExecution {
        val execution = preparation.requireExecution()
        if (execution.status != CompanyProfileEnrichmentStepStatus.SUCCESS ||
            claim.triggerType == CompanyProfileEnrichmentTriggerType.SIGNUP
        ) {
            return execution
        }
        val result =
            projectionUseCase.project(
                ProjectCompanyProfileFromReportCommand(
                    snapshotId = requireNotNull(execution.reportSnapshotId),
                    companyId = requireNotNull(claim.companyId),
                ),
            )
        return if (result.outcome == CompanyProfileReportProjectionOutcome.COMPANY_NOT_FOUND) {
            CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.NO_DATA)
        } else {
            execution
        }
    }
}
