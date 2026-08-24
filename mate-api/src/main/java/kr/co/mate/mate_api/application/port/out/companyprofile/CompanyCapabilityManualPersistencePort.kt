package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityManualInput
import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityManualValues
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID

/** caller가 company mutation lock을 보유한 transaction에서 capability aggregate와 history를 변경하는 저장 경계다. */
interface CompanyCapabilityManualPersistencePort {
    /** caller-held company lock 아래 industry·identity를 잠그고 신규 또는 재활성화 ADD를 저장한다. */
    fun create(command: CreateCompanyCapabilityManualPersistenceCommand): CompanyCapabilityManualStoredValue

    /** caller-held company lock 아래 stable row와 열린 history를 잠그고 exact version UPDATE를 저장한다. */
    fun update(command: UpdateCompanyCapabilityManualPersistenceCommand): CompanyCapabilityManualStoredValue

    /** caller-held company lock 아래 stable 값을 보존하고 active current를 REMOVE로 비활성화한다. */
    fun delete(command: DeleteCompanyCapabilityManualPersistenceCommand)
}

/** capability 신규·재활성화 저장에 필요한 검증값과 확정 주체다. */
data class CreateCompanyCapabilityManualPersistenceCommand(
    val companyId: Long,
    val accountId: Long,
    val industryId: Long,
    val input: CompanyCapabilityManualInput,
    val now: OffsetDateTime,
)

/** capability exact version 수정 저장 command다. */
data class UpdateCompanyCapabilityManualPersistenceCommand(
    val companyId: Long,
    val accountId: Long,
    val assessmentId: UUID,
    val values: CompanyCapabilityManualValues,
    val expectedVersion: Long,
    val now: OffsetDateTime,
)

/** capability manual REMOVE 저장 command다. */
data class DeleteCompanyCapabilityManualPersistenceCommand(
    val companyId: Long,
    val accountId: Long,
    val assessmentId: UUID,
    val now: OffsetDateTime,
)

/** 저장 후 공개 응답에 필요한 capability 값이며 문자열 표현에서 금액을 숨긴다. */
data class CompanyCapabilityManualStoredValue(
    val assessmentId: UUID,
    val version: Long,
    val assessmentSubjectName: String,
    val amountKrw: BigDecimal,
    val assessmentYear: Int?,
    val representativeLicense: Boolean?,
    val confirmedAt: OffsetDateTime,
) {
    override fun toString(): String = "CompanyCapabilityManualStoredValue(assessmentId=$assessmentId, version=$version, values=[REDACTED])"
}
