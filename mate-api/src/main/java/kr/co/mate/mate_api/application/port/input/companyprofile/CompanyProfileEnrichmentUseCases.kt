package kr.co.mate.mate_api.application.port.input.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import java.time.OffsetDateTime
import java.util.UUID

/** 활성 회사 ADMIN의 refresh run 생성·active replay 경계다. */
fun interface CreateCompanyProfileAdminRefreshRunUseCase {
    /** account-scoped key를 회사의 단일 active ADMIN refresh run에 연결하거나 새 run을 만든다. */
    fun create(command: CreateCompanyProfileAdminRefreshRunCommand): CompanyProfileEnrichmentRunResult
}

/** 회사 ADMIN에게만 동일 회사 run의 안전한 진행 상태를 제공하는 경계다. */
fun interface GetCompanyProfileEnrichmentRunStatusUseCase {
    /** 회사 소속과 run 소유 범위를 확인한 뒤 polling 상태를 반환한다. */
    fun get(command: GetCompanyProfileEnrichmentRunStatusCommand): CompanyProfileEnrichmentRunResult
}

/** ADMIN refresh run 생성에 필요한 인증 주체·회사·멱등 키다. */
data class CreateCompanyProfileAdminRefreshRunCommand(
    val accountId: Long,
    val companyId: Long,
    val idempotencyKey: UUID,
)

/** 회사 ADMIN이 polling할 run 범위를 지정하는 값이다. */
data class GetCompanyProfileEnrichmentRunStatusCommand(
    val accountId: Long,
    val companyId: Long,
    val runId: UUID,
)

/** 실패 원문·분류를 제외한 1초 polling 호환 run 상태다. */
data class CompanyProfileEnrichmentRunResult(
    val id: UUID,
    val triggerType: CompanyProfileEnrichmentTriggerType,
    val status: CompanyProfileEnrichmentRunStatus,
    val totalSteps: Int,
    val completedSteps: Int,
    val steps: List<CompanyProfileEnrichmentStepResult>,
    val startedAt: OffsetDateTime?,
    val completedAt: OffsetDateTime?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)

/** source payload나 failure category를 노출하지 않는 step 진행 상태다. */
data class CompanyProfileEnrichmentStepResult(
    val type: CompanyProfileEnrichmentStepType,
    val status: CompanyProfileEnrichmentStepStatus,
    val attemptCount: Int,
    val nextAttemptAt: OffsetDateTime?,
    val completedAt: OffsetDateTime?,
)
