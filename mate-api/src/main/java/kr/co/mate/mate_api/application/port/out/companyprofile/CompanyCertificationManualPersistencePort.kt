package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import java.time.OffsetDateTime

/** certification stable aggregate와 typed history를 한 transaction에서 수기 변경하는 저장 경계다. */
fun interface CompanyCertificationManualPersistencePort {
    /** company와 certification stable row를 잠그고 tri-state version을 저장한다. */
    fun update(command: UpdateCompanyCertificationManualPersistenceCommand): CompanyCertificationManualStoredValue
}

/** certification 수기 저장의 typed 상태·version·확정 주체다. */
data class UpdateCompanyCertificationManualPersistenceCommand(
    val companyId: Long,
    val accountId: Long,
    val type: ProcurementCompanyCertificationType,
    val status: CompanyProfileCertificationStatus,
    val expectedVersion: Long,
    val now: OffsetDateTime,
)

/** 저장 후 공개 응답에 필요한 certification 값이다. */
data class CompanyCertificationManualStoredValue(
    val type: ProcurementCompanyCertificationType,
    val status: CompanyProfileCertificationStatus,
    val version: Long,
    val confirmedAt: OffsetDateTime,
)
