package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import java.time.LocalDate
import java.time.OffsetDateTime

/** 회사의 active certification 확정 row만 bounded하게 읽는 persistence 경계다. */
fun interface CompanyPublicCertificationReadPort {
    /** row 부재 보완은 application이 소유하도록 저장된 active row만 반환한다. */
    fun findActive(
        companyId: Long,
        limit: Int,
    ): List<CompanyPublicCertificationReadModel>
}

/** certification current row의 공개 가능한 확정값과 provenance다. */
data class CompanyPublicCertificationReadModel(
    val type: ProcurementCompanyCertificationType,
    val status: CompanyProfileCertificationStatus,
    val version: Long,
    val source: CompanyProfileValueSource,
    val snapshotDate: LocalDate?,
    val confirmedAt: OffsetDateTime,
) {
    init {
        require(version > 0L) { "Certification version must be positive" }
    }
}
