package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileReportProjectionOutcome
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportResult
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportStepSourcePort
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportStepSourceResult
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.util.UUID

class G2bCapabilityReportStepExecutorTest {
    private val sourcePort = mock(ProcurementCompanyReportStepSourcePort::class.java)
    private val projectionUseCase = mock(ProjectCompanyProfileFromReportUseCase::class.java)
    private val executor = G2bCapabilityReportStepExecutor(sourcePort, projectionUseCase)

    @Test
    fun `generic non G2B SUCCESS는 report snapshot 없이 표현할 수 있다`() {
        assertThat(CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.SUCCESS).reportSnapshotId)
            .isNull()
    }

    @Test
    fun `latest snapshot 또는 exact report company가 없을 때만 NO_DATA다`() {
        val claim = claim()
        `when`(sourcePort.find(claim)).thenReturn(ProcurementCompanyReportStepSourceResult.NoAuthoritativeSnapshot)
        assertThat(executor.prepare(claim).status).isEqualTo(CompanyProfileEnrichmentStepStatus.NO_DATA)

        `when`(sourcePort.find(claim)).thenReturn(ProcurementCompanyReportStepSourceResult.ExactCompanyAbsent)
        assertThat(executor.prepare(claim).status).isEqualTo(CompanyProfileEnrichmentStepStatus.NO_DATA)
        verifyNoInteractions(projectionUseCase)
    }

    @Test
    fun `usable report는 signup에서 snapshot만 보존하고 admin에서는 기존 projection 결과를 적용한다`() {
        val snapshotId = UUID.randomUUID()
        val signup = claim(trigger = CompanyProfileEnrichmentTriggerType.SIGNUP, companyId = null)
        `when`(sourcePort.find(signup)).thenReturn(ProcurementCompanyReportStepSourceResult.Usable(snapshotId))
        val preparedSignup = executor.prepare(signup)
        assertThat(executor.applyWithinFence(signup, preparedSignup)).isEqualTo(preparedSignup)

        val admin = claim()
        `when`(sourcePort.find(admin)).thenReturn(ProcurementCompanyReportStepSourceResult.Usable(snapshotId))
        doAnswer { ProjectCompanyProfileFromReportResult(CompanyProfileReportProjectionOutcome.REPLAYED, 0, 0, 0) }
            .`when`(projectionUseCase)
            .project(anyProjectionCommand())
        assertThat(executor.applyWithinFence(admin, executor.prepare(admin)).status)
            .isEqualTo(CompanyProfileEnrichmentStepStatus.SUCCESS)
    }

    @Test
    fun `exact company가 apply 전에 삭제되면 NO_DATA로 닫는다`() {
        val snapshotId = UUID.randomUUID()
        val admin = claim()
        `when`(sourcePort.find(admin)).thenReturn(ProcurementCompanyReportStepSourceResult.Usable(snapshotId))
        doAnswer { ProjectCompanyProfileFromReportResult(CompanyProfileReportProjectionOutcome.COMPANY_NOT_FOUND, 0, 0, 0) }
            .`when`(projectionUseCase)
            .project(anyProjectionCommand())

        assertThat(executor.applyWithinFence(admin, executor.prepare(admin)).status)
            .isEqualTo(CompanyProfileEnrichmentStepStatus.NO_DATA)
    }

    private fun claim(
        trigger: CompanyProfileEnrichmentTriggerType = CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH,
        companyId: Long? = 1L,
    ): CompanyProfileEnrichmentStepClaim =
        CompanyProfileEnrichmentStepClaim(
            stepId = UUID.randomUUID(),
            runId = UUID.randomUUID(),
            type = CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT,
            attemptCount = 1,
            leaseOwner = UUID.randomUUID(),
            triggerType = trigger,
            accountBusinessConnectionId = if (trigger == CompanyProfileEnrichmentTriggerType.SIGNUP) UUID.randomUUID() else null,
            companyId = companyId,
        )

    private fun anyProjectionCommand(): ProjectCompanyProfileFromReportCommand {
        org.mockito.ArgumentMatchers.any<ProjectCompanyProfileFromReportCommand>()
        return ProjectCompanyProfileFromReportCommand(UUID.randomUUID(), 1L)
    }
}
