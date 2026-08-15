package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformanceCursorPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformancePeriodReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriodStatus
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePolicy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class FinalizePublicProcurementPerformanceStepServiceTest {
    @Test
    fun `attempt 1 incomplete cursor는 영구 실패하되 cursor 상태를 변환하지 않는다`() {
        val cursorPort = mock(CompanyProcurementPerformanceCursorPersistencePort::class.java)
        val claim = claim(attemptCount = 1)
        `when`(cursorPort.findAllForUpdate(claim.stepId)).thenReturn(periods(PublicProcurementPerformancePeriodStatus.SUCCESS).take(5))

        val result = service(cursorPort).finalize(claim)

        assertThat(result.status).isEqualTo(CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE)
        assertThat(result.failureCategory).isEqualTo("PUBLIC_STATS_CURSOR_INCOMPLETE")
        verify(cursorPort).findAllForUpdate(claim.stepId)
        verifyNoMoreInteractions(cursorPort)
    }

    @Test
    fun `attempt 4 incomplete cursor는 pending과 transient ordinal만 retry exhausted 처리한다`() {
        val cursorPort = mock(CompanyProcurementPerformanceCursorPersistencePort::class.java)
        val claim = claim(attemptCount = 4)
        val stored =
            listOf(
                period(0, PublicProcurementPerformancePeriodStatus.SUCCESS),
                period(1, PublicProcurementPerformancePeriodStatus.PENDING),
                period(2, PublicProcurementPerformancePeriodStatus.TRANSIENT_FAILURE),
                period(3, PublicProcurementPerformancePeriodStatus.NO_DATA),
            )
        `when`(cursorPort.findAllForUpdate(claim.stepId)).thenReturn(stored)

        val result = service(cursorPort).finalize(claim)

        assertThat(result.status).isEqualTo(CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE)
        verify(cursorPort).markRetryExhausted(claim.stepId, listOf(1, 2), NOW)
    }

    @Test
    fun `여섯 cursor의 success와 no data 혼합은 SUCCESS이고 변환 ordinal은 없다`() {
        val cursorPort = mock(CompanyProcurementPerformanceCursorPersistencePort::class.java)
        val claim = claim(attemptCount = 1)
        val stored =
            listOf(period(0, PublicProcurementPerformancePeriodStatus.SUCCESS)) +
                (1..5).map { period(it, PublicProcurementPerformancePeriodStatus.NO_DATA) }
        `when`(cursorPort.findAllForUpdate(claim.stepId)).thenReturn(stored)

        val result = service(cursorPort).finalize(claim)

        assertThat(result.status).isEqualTo(CompanyProfileEnrichmentStepStatus.SUCCESS)
        assertThat(result.failureCategory).isNull()
        verify(cursorPort).markRetryExhausted(claim.stepId, emptyList(), NOW)
    }

    @Test
    fun `expired recovery는 전달된 시각으로 attempt 4 cursor를 terminalize한다`() {
        val cursorPort = mock(CompanyProcurementPerformanceCursorPersistencePort::class.java)
        val claim = claim(attemptCount = 4)
        `when`(cursorPort.findAllForUpdate(claim.stepId))
            .thenReturn(
                listOf(period(0, PublicProcurementPerformancePeriodStatus.TRANSIENT_FAILURE)) +
                    (1..5).map { period(it, PublicProcurementPerformancePeriodStatus.NO_DATA) },
            )

        val recovery = service(cursorPort).recoverExpired(claim, EXPIRED_AT)

        assertThat(recovery.execution.status).isEqualTo(CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE)
        assertThat(recovery.execution.failureCategory).isEqualTo(PublicProcurementPerformancePolicy.RETRY_EXHAUSTED_CATEGORY)
        verify(cursorPort).markRetryExhausted(claim.stepId, listOf(0), EXPIRED_AT)
    }

    private fun service(cursorPort: CompanyProcurementPerformanceCursorPersistencePort) =
        FinalizePublicProcurementPerformanceStepService(cursorPort, CLOCK)

    private fun periods(status: PublicProcurementPerformancePeriodStatus) = (0..5).map { period(it, status) }

    private fun period(
        ordinal: Int,
        status: PublicProcurementPerformancePeriodStatus,
    ) = CompanyProcurementPerformancePeriodReadModel(UUID.randomUUID(), ordinal, status, 1, 1)

    private fun claim(attemptCount: Int) =
        CompanyProfileEnrichmentStepClaim(
            stepId = UUID.randomUUID(),
            runId = UUID.randomUUID(),
            type = CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE,
            attemptCount = attemptCount,
            leaseOwner = UUID.randomUUID(),
            triggerType = CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH,
            accountBusinessConnectionId = null,
            companyId = 1,
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T12:00:00Z")
        val EXPIRED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-15T12:05:00Z")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-15T12:00:00Z"), ZoneOffset.UTC)
    }
}
