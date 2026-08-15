package kr.co.mate.mate_api.application.port.input.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import java.time.LocalDate
import java.time.OffsetDateTime

/** active company ADMIN이 세 public certification의 확정 상태를 조회하는 경계다. */
fun interface GetCompanyPublicCertificationsUseCase {
    /** row가 없는 certification도 provenance 없는 UNKNOWN으로 보완해 반환한다. */
    fun get(command: GetCompanyPublicCertificationsCommand): CompanyPublicCertificationsResult
}

/** certification profile 조회의 인증 주체와 회사 범위다. */
data class GetCompanyPublicCertificationsCommand(
    val accountId: Long,
    val companyId: Long,
)

/** 세 certification을 명시적 정책 순서로 담은 결과다. */
data class CompanyPublicCertificationsResult(
    val items: List<CompanyPublicCertificationResult>,
)

/** 관측 UNKNOWN과 row 부재 UNKNOWN을 nullable provenance로 구분하는 certification 결과다. */
data class CompanyPublicCertificationResult(
    val type: ProcurementCompanyCertificationType,
    val status: CompanyProfileCertificationStatus,
    val version: Long,
    val source: CompanyProfileValueSource?,
    val snapshotDate: LocalDate?,
    val confirmedAt: OffsetDateTime?,
) {
    init {
        require(
            (source == null && version == 0L) ||
                (source != null && version > 0L),
        ) { "Certification version must match persisted or synthesized state" }
    }
}
