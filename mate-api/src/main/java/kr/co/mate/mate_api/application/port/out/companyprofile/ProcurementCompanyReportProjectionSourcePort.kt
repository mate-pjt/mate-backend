package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityCandidate
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationCandidate
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** PROCESSED report와 exact business-number 회사만 projection candidate로 읽는 output port다. */
fun interface ProcurementCompanyReportProjectionSourcePort {
    /** 회사명·회사유형을 제외하고 snapshot metadata와 typed observation 후보만 읽는다. */
    fun load(
        snapshotId: UUID,
        companyId: Long,
    ): ProcurementCompanyReportProjectionSourceResult
}

/** source 조회가 authoritative 여부와 exact company 존재를 명시적으로 구분한 결과다. */
sealed interface ProcurementCompanyReportProjectionSourceResult {
    /** snapshot이 PROCESSED가 아니거나 존재하지 않는 결과다. */
    data object NotAuthoritative : ProcurementCompanyReportProjectionSourceResult

    /** exact company가 존재하지 않거나 soft-delete된 결과다. */
    data object CompanyNotFound : ProcurementCompanyReportProjectionSourceResult

    /** full snapshot에 회사 row가 없으면 빈 후보를 갖는 authoritative source다. */
    data class Authoritative(
        val snapshotId: UUID,
        val snapshotDate: LocalDate,
        val processedAt: OffsetDateTime,
        val capabilities: List<CompanyProfileCapabilityCandidate>,
        val certifications: List<CompanyProfileCertificationCandidate>,
    ) : ProcurementCompanyReportProjectionSourceResult
}
