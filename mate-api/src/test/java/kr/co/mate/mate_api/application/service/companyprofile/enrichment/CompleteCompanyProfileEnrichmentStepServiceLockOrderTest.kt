package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentRunPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentRunTargetPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepPersistencePort
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRun
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStep
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.global.config.properties.CompanyProfileEnrichmentWorkerProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class CompleteCompanyProfileEnrichmentStepServiceLockOrderTest {
    private val runPort = mock(CompanyProfileEnrichmentRunPersistencePort::class.java)
    private val runTargetPort = mock(CompanyProfileEnrichmentRunTargetPort::class.java)
    private val stepPort = mock(CompanyProfileEnrichmentStepPersistencePort::class.java)
    private val executor =
        object : CompanyProfileEnrichmentStepExecutor {
            override val type = STEP_TYPE

            override fun prepare(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentStepPreparation =
                error("이 테스트는 준비 단계를 호출하지 않습니다.")
        }
    private val registry = CompanyProfileEnrichmentStepExecutorRegistry(listOf(executor))
    private val service =
        CompleteCompanyProfileEnrichmentStepService(
            runPort,
            runTargetPort,
            stepPort,
            registry,
            CompanyProfileEnrichmentWorkerProperties(),
            Clock.fixed(Instant.parse("2026-08-30T12:00:00Z"), ZoneOffset.UTC),
        )

    @Test
    fun `관리자 조회 성공 결과는 회사부터 잠근 뒤 작업과 단계를 확인한다`() {
        val claim = claim(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, COMPANY_ID)
        prepareActiveCompletion(claim)

        val result = service.completeWithResult(claim, EXECUTION)

        assertThat(result).isInstanceOf(CompanyProfileEnrichmentStepCommitResult.Applied::class.java)
        val order = inOrder(runTargetPort, runPort, stepPort)
        order.verify(runTargetPort).lockBusinessNumber(COMPANY_ID)
        order.verify(runPort).findByIdForUpdate(RUN_ID)
        order.verify(stepPort).findClaimedForUpdate(claim, NOW)
    }

    @Test
    fun `회사가 사라진 관리자 조회 결과는 작업을 따로 잠그지 않고 버린다`() {
        val claim = claim(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, COMPANY_ID)
        `when`(runTargetPort.lockBusinessNumber(COMPANY_ID)).thenReturn(null)

        val result = service.completeWithResult(claim, EXECUTION)

        assertThat(result).isEqualTo(CompanyProfileEnrichmentStepCommitResult.Discarded)
        verify(runPort, never()).findByIdForUpdate(RUN_ID)
        verifyNoInteractions(stepPort)
    }

    @Test
    fun `가입 조회 성공 결과는 회사 잠금 없이 기존 작업과 단계를 확인한다`() {
        val claim = claim(CompanyProfileEnrichmentTriggerType.SIGNUP, companyId = null)
        prepareActiveCompletion(claim)

        assertThat(service.completeWithResult(claim, EXECUTION))
            .isInstanceOf(CompanyProfileEnrichmentStepCommitResult.Applied::class.java)

        verifyNoInteractions(runTargetPort)
    }

    @Test
    fun `실패 기록과 만료 복구는 회사 잠금을 추가하지 않는다`() {
        val claim = claim(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, COMPANY_ID)
        `when`(runPort.findByIdForUpdate(RUN_ID)).thenReturn(null)
        `when`(stepPort.lockRunWithExpiredStep(NOW)).thenReturn(null)

        assertThat(service.failAfterExceptionWithResult(claim))
            .isEqualTo(CompanyProfileEnrichmentStepCommitResult.Discarded)
        assertThat(service.recoverOneExpiredWithResult()).isNull()

        verifyNoInteractions(runTargetPort)
    }

    private fun prepareActiveCompletion(claim: CompanyProfileEnrichmentStepClaim) {
        if (claim.triggerType == CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH) {
            `when`(runTargetPort.lockBusinessNumber(COMPANY_ID)).thenReturn(BusinessNumber("1234567891"))
        }
        val run = mock(CompanyProfileEnrichmentRun::class.java)
        `when`(run.status).thenReturn(CompanyProfileEnrichmentRunStatus.RUNNING)
        `when`(runPort.findByIdForUpdate(RUN_ID)).thenReturn(run)
        `when`(stepPort.findClaimedForUpdate(claim, NOW)).thenReturn(mock(CompanyProfileEnrichmentStep::class.java))
        `when`(stepPort.findStatuses(RUN_ID))
            .thenReturn(
                listOf(
                    CompanyProfileEnrichmentStepStatus.NO_DATA,
                    CompanyProfileEnrichmentStepStatus.PENDING,
                    CompanyProfileEnrichmentStepStatus.PENDING,
                ),
            )
    }

    private fun claim(
        triggerType: CompanyProfileEnrichmentTriggerType,
        companyId: Long?,
    ) = CompanyProfileEnrichmentStepClaim(
        stepId = STEP_ID,
        runId = RUN_ID,
        type = STEP_TYPE,
        attemptCount = 1,
        leaseOwner = WORKER_ID,
        triggerType = triggerType,
        accountBusinessConnectionId = if (triggerType == CompanyProfileEnrichmentTriggerType.SIGNUP) CONNECTION_ID else null,
        companyId = companyId,
    )

    private companion object {
        const val COMPANY_ID = 7L
        val RUN_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000001")
        val STEP_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000002")
        val WORKER_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000003")
        val CONNECTION_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000004")
        val STEP_TYPE = CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES
        val NOW = java.time.OffsetDateTime.parse("2026-08-30T12:00:00Z")
        val EXECUTION = CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.NO_DATA)
    }
}
