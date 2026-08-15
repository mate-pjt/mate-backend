package kr.co.mate.mate_api.application.port.out.companyprofile

import java.util.UUID

/** G2B step이 최신 authoritative snapshot의 exact 회사 관측 존재만 판정하는 경계다. */
fun interface ProcurementCompanyReportStepSourcePort {
    /** claim 대상의 latest authoritative exact-company 관측 존재 여부를 반환한다. */
    fun find(claim: CompanyProfileEnrichmentStepClaim): ProcurementCompanyReportStepSourceResult
}

/** G2B report step이 원문을 노출하지 않고 사용할 source 상태다. */
sealed interface ProcurementCompanyReportStepSourceResult {
    data object NoAuthoritativeSnapshot : ProcurementCompanyReportStepSourceResult

    data object ExactCompanyAbsent : ProcurementCompanyReportStepSourceResult

    data class Usable(
        val snapshotId: UUID,
    ) : ProcurementCompanyReportStepSourceResult

    data class InvalidSchema(
        val category: String,
    ) : ProcurementCompanyReportStepSourceResult
}
