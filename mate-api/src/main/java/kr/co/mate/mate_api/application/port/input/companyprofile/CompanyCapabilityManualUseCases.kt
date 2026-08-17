package kr.co.mate.mate_api.application.port.input.companyprofile

import java.math.BigDecimal
import java.util.UUID

/** active company ADMIN이 capability 수기 항목을 생성하는 경계다. */
fun interface CreateCompanyCapabilityAssessmentUseCase {
    /** 검증된 수기 capability를 생성하거나 inactive stable ID를 재활성화한다. */
    fun create(command: CreateCompanyCapabilityAssessmentCommand): CompanyConstructionCapabilityAssessmentResult
}

/** active company ADMIN이 capability 수기 항목의 금액·연도·대표면허를 수정하는 경계다. */
fun interface UpdateCompanyCapabilityAssessmentUseCase {
    /** exact expectedVersion으로 전체 수기값을 변경한다. */
    fun update(command: UpdateCompanyCapabilityAssessmentCommand): CompanyConstructionCapabilityAssessmentResult
}

/** active company ADMIN이 capability 수기 항목을 이력을 보존하며 비활성화하는 경계다. */
fun interface DeleteCompanyCapabilityAssessmentUseCase {
    /** active capability를 manual REMOVE history와 함께 비활성화한다. */
    fun delete(command: DeleteCompanyCapabilityAssessmentCommand)
}

/** capability 수기 생성 입력이며 문자열 표현에서 표시명과 금액을 숨긴다. */
data class CreateCompanyCapabilityAssessmentCommand(
    val accountId: Long,
    val companyId: Long,
    val industryId: Long,
    val assessmentSubjectName: String,
    val amountKrw: BigDecimal,
    val assessmentYear: Int?,
    val representativeLicense: Boolean?,
) {
    override fun toString(): String = "CreateCompanyCapabilityAssessmentCommand(companyId=$companyId, values=[REDACTED])"
}

/** capability 수기 수정 입력이며 expectedVersion으로 optimistic concurrency를 지킨다. */
data class UpdateCompanyCapabilityAssessmentCommand(
    val accountId: Long,
    val companyId: Long,
    val assessmentId: UUID,
    val amountKrw: BigDecimal,
    val assessmentYear: Int?,
    val representativeLicense: Boolean?,
    val expectedVersion: Long,
) {
    override fun toString(): String =
        "UpdateCompanyCapabilityAssessmentCommand(companyId=$companyId, assessmentId=$assessmentId, values=[REDACTED])"
}

/** capability 수기 삭제의 회사 범위와 stable ID다. */
data class DeleteCompanyCapabilityAssessmentCommand(
    val accountId: Long,
    val companyId: Long,
    val assessmentId: UUID,
)
