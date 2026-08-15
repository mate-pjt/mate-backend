package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.OffsetDateTime
import java.util.UUID

class CompanyProfileEnrichmentStepExecutorTest {
    private val execution = CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.SUCCESS)
    private val executor =
        object : CompanyProfileEnrichmentStepExecutor {
            override val type = CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE

            override fun prepare(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentStepPreparation = execution
        }

    @Test
    fun `기본 apply는 report snapshot이 없는 non-G2B SUCCESS execution을 그대로 반환한다`() {
        val applied = executor.applyWithinFence(claim(), execution)

        assertThat(applied).isSameAs(execution)
        assertThat(applied.reportSnapshotId).isNull()
    }

    @Test
    fun `기본 expired recovery hook은 외부 작업 없이 unsupported를 반환한다`() {
        assertThat(executor.recoverExpiredWithinFence(claim(), NOW)).isNull()
    }

    @Test
    fun `기본 apply는 다른 preparation subtype을 명시적으로 거부한다`() {
        val foreignPreparation = object : CompanyProfileEnrichmentStepPreparation {}

        assertThrows<IllegalArgumentException> {
            executor.applyWithinFence(claim(), foreignPreparation)
        }
    }

    @Test
    fun `expired recovery 결과는 terminal execution만 허용한다`() {
        assertThrows<IllegalArgumentException> {
            ExpiredCompanyProfileEnrichmentStepRecoveryResult(
                CompanyProfileEnrichmentStepExecution(
                    CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE,
                    failureCategory = "SAFE_FAILURE",
                ),
            )
        }
    }

    private fun claim() =
        CompanyProfileEnrichmentStepClaim(
            stepId = UUID.fromString("00000000-0000-0000-0000-000000000721"),
            runId = UUID.fromString("00000000-0000-0000-0000-000000000722"),
            type = executor.type,
            attemptCount = 1,
            leaseOwner = UUID.fromString("00000000-0000-0000-0000-000000000723"),
            triggerType = CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH,
            accountBusinessConnectionId = null,
            companyId = 7L,
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T01:00:00Z")
    }
}
