package kr.co.mate.mate_api.application.port.input.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType

/** active company ADMIN이 public certification tri-state를 수기로 확정하는 경계다. */
fun interface UpdateCompanyPublicCertificationUseCase {
    /** row 부재 version 0 또는 저장 row의 exact version으로 certification을 확정한다. */
    fun update(command: UpdateCompanyPublicCertificationCommand): CompanyPublicCertificationResult
}

/** explicit nullable value와 expectedVersion을 함께 전달하는 certification 수기 입력이다. */
data class UpdateCompanyPublicCertificationCommand(
    val accountId: Long,
    val companyId: Long,
    val certificationType: ProcurementCompanyCertificationType,
    val value: Boolean?,
    val expectedVersion: Long,
)
