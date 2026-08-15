package kr.co.mate.mate_api.application.service.companyprofile.projection

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileReportProjectionOutcome
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportResult
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportProjectionSourcePort
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportProjectionSourceResult
import kr.co.mate.mate_api.global.exception.CompanyProfileProjectionErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** immutable report 후보 조회와 회사 단위 transaction을 분리하는 projection orchestrator다. */
@Service
class ProjectCompanyProfileFromReportService(
    private val sourcePort: ProcurementCompanyReportProjectionSourcePort,
    private val transactionService: ProjectCompanyProfileFromReportTransactionService,
) : ProjectCompanyProfileFromReportUseCase {
    override fun project(command: ProjectCompanyProfileFromReportCommand): ProjectCompanyProfileFromReportResult =
        when (val source = sourcePort.load(command.snapshotId, command.companyId)) {
            ProcurementCompanyReportProjectionSourceResult.NotAuthoritative ->
                throw MateException(CompanyProfileProjectionErrorCode.SNAPSHOT_NOT_AUTHORITATIVE)

            ProcurementCompanyReportProjectionSourceResult.CompanyNotFound -> notFoundResult()
            is ProcurementCompanyReportProjectionSourceResult.Authoritative ->
                transactionService.project(command.companyId, source)
        }

    private fun notFoundResult() =
        ProjectCompanyProfileFromReportResult(
            outcome = CompanyProfileReportProjectionOutcome.COMPANY_NOT_FOUND,
            initialValueCount = 0,
            provenanceCount = 0,
            proposalItemCount = 0,
        )
}
