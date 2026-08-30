package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentRunResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfileAdminRefreshRunCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfileAdminRefreshRunUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileEnrichmentRunStatusCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileEnrichmentRunStatusUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.BindCompanyProfileEnrichmentRunRequestCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentQueryPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentRunPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentRunTargetPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepPersistencePort
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentPolicy
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRun
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStep
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.global.exception.CompanyProfileEnrichmentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** refresh leaf 기반 멱등 생성과 signup connection run lifecycle을 짧은 transaction으로 조정한다. */
@Service
class CompanyProfileEnrichmentRunService(
    private val runTargets: CompanyProfileEnrichmentRunTargetPort,
    private val authorization: CompanyAuthorizationUseCase,
    private val runPort: CompanyProfileEnrichmentRunPersistencePort,
    private val stepPort: CompanyProfileEnrichmentStepPersistencePort,
    private val queryPort: CompanyProfileEnrichmentQueryPort,
    private val clock: Clock,
) : CreateCompanyProfileAdminRefreshRunUseCase,
    GetCompanyProfileEnrichmentRunStatusUseCase {
    /** 회사 mutation lock 뒤 최신 권한을 확인하고 account-scoped key를 단일 active run에 연결한다. */
    @Transactional
    override fun create(command: CreateCompanyProfileAdminRefreshRunCommand): CompanyProfileEnrichmentRunResult {
        require(command.accountId > 0L && command.companyId > 0L) { "Profile enrichment IDs must be positive" }
        val businessNumber = runTargets.lockBusinessNumber(command.companyId) ?: notFound()
        requireRefreshPermission(command.accountId, command.companyId)

        runPort.findRequest(command.accountId, command.idempotencyKey)?.let { request ->
            if (request.companyId != command.companyId) conflict()
            return requiredResult(request.runId)
        }
        val now = OffsetDateTime.now(clock)
        val run =
            runPort.findActiveByCompany(command.companyId)
                ?: createRun(
                    accountId = command.accountId,
                    triggerType = CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH,
                    companyId = command.companyId,
                    accountBusinessConnectionId = null,
                    businessNumber = businessNumber,
                    now = now,
                )
        bindRequest(command, run.id, now)
        return requiredResult(run.id)
    }

    /** refresh leaf가 있는 구성원만 같은 회사 run을 읽으며 cross-company ID는 not-found로 축약한다. */
    @Transactional(readOnly = true)
    override fun get(command: GetCompanyProfileEnrichmentRunStatusCommand): CompanyProfileEnrichmentRunResult {
        requireRefreshPermission(command.accountId, command.companyId)
        val run = runPort.findById(command.runId)
        if (run?.companyId != command.companyId || run.triggerType != CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH) notFound()
        return requiredResult(command.runId)
    }

    private fun requireRefreshPermission(
        accountId: Long,
        companyId: Long,
    ) {
        authorization.requirePermission(accountId, companyId, CompanyPermission.COMPANY_INFORMATION_REFRESH_REQUEST)
    }

    private fun createRun(
        accountId: Long,
        triggerType: CompanyProfileEnrichmentTriggerType,
        companyId: Long?,
        accountBusinessConnectionId: UUID?,
        businessNumber: BusinessNumber,
        now: OffsetDateTime,
    ): CompanyProfileEnrichmentRun {
        val run =
            CompanyProfileEnrichmentRun(
                id = UUID.randomUUID(),
                accountBusinessConnectionId = accountBusinessConnectionId,
                companyId = companyId,
                businessNumber = businessNumber,
                requestedByAccountId = accountId,
                triggerType = triggerType,
                status = CompanyProfileEnrichmentRunStatus.PENDING,
                totalSteps = CompanyProfileEnrichmentPolicy.TOTAL_STEPS,
                completedSteps = 0,
                startedAt = null,
                completedAt = null,
                createdAt = now,
                updatedAt = now,
            )
        runPort.insert(run)
        stepPort.insertAll(CompanyProfileEnrichmentStepType.entries.map { newStep(run.id, it, now) })
        return run
    }

    private fun newStep(
        runId: UUID,
        type: CompanyProfileEnrichmentStepType,
        now: OffsetDateTime,
    ): CompanyProfileEnrichmentStep =
        CompanyProfileEnrichmentStep(
            id = UUID.randomUUID(),
            runId = runId,
            type = type,
            status = CompanyProfileEnrichmentStepStatus.PENDING,
            attemptCount = 0,
            nextAttemptAt = now,
            leaseOwner = null,
            leaseUntil = null,
            lastAttemptStartedAt = null,
            lastFailureCategory = null,
            completedAt = null,
            createdAt = now,
            updatedAt = now,
        )

    private fun bindRequest(
        command: CreateCompanyProfileAdminRefreshRunCommand,
        runId: UUID,
        now: OffsetDateTime,
    ) {
        val inserted =
            runPort.bindRequest(
                BindCompanyProfileEnrichmentRunRequestCommand(
                    accountId = command.accountId,
                    idempotencyKey = command.idempotencyKey,
                    companyId = command.companyId,
                    runId = runId,
                    createdAt = now,
                ),
            )
        if (!inserted) {
            val existing = runPort.findRequest(command.accountId, command.idempotencyKey)
            if (existing?.companyId != command.companyId || existing.runId != runId) conflict()
        }
    }

    private fun requiredResult(runId: UUID): CompanyProfileEnrichmentRunResult = queryPort.findRun(runId) ?: notFound()

    private fun conflict(): Nothing = throw MateException(CompanyProfileEnrichmentErrorCode.IDEMPOTENCY_CONFLICT)

    private fun notFound(): Nothing = throw MateException(CompanyProfileEnrichmentErrorCode.RUN_NOT_FOUND)
}
