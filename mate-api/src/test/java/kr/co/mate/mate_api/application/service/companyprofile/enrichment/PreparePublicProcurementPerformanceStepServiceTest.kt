package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformancePeriodCandidate
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformancePeriodReservation
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumber
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumberPort
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementPerformanceQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementPerformanceResult
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementStatisticsPermitPort
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementStatisticsPort
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriod
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriodType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

class PreparePublicProcurementPerformanceStepServiceTest {
    @Test
    fun `target이 사라졌으면 NO_DATA이고 period 초기화도 하지 않는다`() {
        val transactionService = mock(PublicProcurementPerformancePeriodTransactionService::class.java)
        val permit = mock(PublicProcurementStatisticsPermitPort::class.java)
        val statistics = mock(PublicProcurementStatisticsPort::class.java)

        val result = service(transactionService, permit, statistics, target = null).prepare(claim())

        assertThat(result).isInstanceOfSatisfying(CompanyProfileEnrichmentStepExecution::class.java) {
            assertThat(it.status).isEqualTo(CompanyProfileEnrichmentStepStatus.NO_DATA)
        }
        verifyNoInteractions(transactionService, permit, statistics)
    }

    @Test
    fun `초기화 fence가 닫히면 limiter와 HTTP를 사용하지 않는다`() {
        val claim = claim()
        val transactionService = mock(PublicProcurementPerformancePeriodTransactionService::class.java)
        val permit = mock(PublicProcurementStatisticsPermitPort::class.java)
        val statistics = mock(PublicProcurementStatisticsPort::class.java)
        `when`(transactionService.initializeAndReuse(claim, BUSINESS_NUMBER)).thenReturn(false)

        val result = service(transactionService, permit, statistics).prepare(claim)

        assertThat(result).isSameAs(PublicProcurementPerformancePreparation)
        verifyNoInteractions(permit, statistics)
    }

    @Test
    fun `완료연도 cache만으로 닫힌 step은 limiter와 HTTP를 사용하지 않는다`() {
        val claim = claim()
        val transactionService = mock(PublicProcurementPerformancePeriodTransactionService::class.java)
        val permit = mock(PublicProcurementStatisticsPermitPort::class.java)
        val statistics = mock(PublicProcurementStatisticsPort::class.java)
        `when`(transactionService.initializeAndReuse(claim, BUSINESS_NUMBER)).thenReturn(true)
        `when`(transactionService.findNextCandidate(claim)).thenReturn(null)

        val result = service(transactionService, permit, statistics).prepare(claim)

        assertThat(result).isSameAs(PublicProcurementPerformancePreparation)
        verifyNoInteractions(permit, statistics)
    }

    @Test
    fun `permit 대기 뒤 lease reserve가 실패하면 HTTP를 호출하지 않는다`() {
        val claim = claim()
        val transactionService = mock(PublicProcurementPerformancePeriodTransactionService::class.java)
        val permit = mock(PublicProcurementStatisticsPermitPort::class.java)
        val statistics = mock(PublicProcurementStatisticsPort::class.java)
        val candidate =
            CompanyProcurementPerformancePeriodCandidate(
                UUID.randomUUID(),
                PublicProcurementPerformancePeriod(
                    0,
                    2026,
                    PublicProcurementPerformancePeriodType.CURRENT_YTD,
                    LocalDate.of(2026, 1, 1),
                    LocalDate.of(2026, 8, 31),
                ),
                0,
            )
        `when`(transactionService.initializeAndReuse(claim, BUSINESS_NUMBER)).thenReturn(true)
        `when`(transactionService.findNextCandidate(claim)).thenReturn(candidate)
        `when`(transactionService.renewAndReserve(claim, candidate)).thenReturn(null)

        service(transactionService, permit, statistics).prepare(claim)

        verify(permit).acquire()
        verifyNoInteractions(statistics)
    }

    @Test
    fun `fresh period commit 뒤 다음 후보가 없으면 exact 월 query 한 번만 호출한다`() {
        val claim = claim()
        val transactionService = mock(PublicProcurementPerformancePeriodTransactionService::class.java)
        val permit = mock(PublicProcurementStatisticsPermitPort::class.java)
        val capturedQueries = mutableListOf<PublicProcurementPerformanceQuery>()
        val candidate = candidate()
        val reservation = reservation(candidate)
        val result = PublicProcurementPerformanceResult.NoData(OffsetDateTime.parse("2026-08-15T12:00:00+09:00"))
        val statistics =
            PublicProcurementStatisticsPort {
                capturedQueries += it
                result
            }
        `when`(transactionService.initializeAndReuse(claim, BUSINESS_NUMBER)).thenReturn(true)
        `when`(transactionService.findNextCandidate(claim)).thenReturn(candidate, null)
        `when`(transactionService.renewAndReserve(claim, candidate)).thenReturn(reservation)
        `when`(transactionService.record(claim, reservation, result)).thenReturn(true)

        service(transactionService, permit, statistics).prepare(claim)

        assertThat(capturedQueries.single().periodStart.toString()).isEqualTo("2026-01")
        assertThat(capturedQueries.single().periodEnd.toString()).isEqualTo("2026-08")
        verify(transactionService, times(2)).findNextCandidate(claim)
    }

    @Test
    fun `HTTP 결과 record fence가 닫히면 같은 attempt에서 다음 period를 호출하지 않는다`() {
        val claim = claim()
        val transactionService = mock(PublicProcurementPerformancePeriodTransactionService::class.java)
        val permit = mock(PublicProcurementStatisticsPermitPort::class.java)
        var statisticsCalls = 0
        val candidate = candidate()
        val reservation = reservation(candidate)
        val result = PublicProcurementPerformanceResult.NoData(OffsetDateTime.parse("2026-08-15T12:00:00+09:00"))
        val statistics =
            PublicProcurementStatisticsPort {
                statisticsCalls += 1
                result
            }
        `when`(transactionService.initializeAndReuse(claim, BUSINESS_NUMBER)).thenReturn(true)
        `when`(transactionService.findNextCandidate(claim)).thenReturn(candidate)
        `when`(transactionService.renewAndReserve(claim, candidate)).thenReturn(reservation)
        `when`(transactionService.record(claim, reservation, result)).thenReturn(false)

        service(transactionService, permit, statistics).prepare(claim)

        assertThat(statisticsCalls).isEqualTo(1)
        verify(transactionService).record(claim, reservation, result)
        verify(transactionService).findNextCandidate(claim)
    }

    private fun service(
        transactionService: PublicProcurementPerformancePeriodTransactionService,
        permit: PublicProcurementStatisticsPermitPort,
        statistics: PublicProcurementStatisticsPort,
        target: CompanyProfileEnrichmentTargetBusinessNumber? = BUSINESS_NUMBER,
    ) = PreparePublicProcurementPerformanceStepService(
        CompanyProfileEnrichmentTargetBusinessNumberPort { target },
        statistics,
        transactionService,
        permit,
    )

    private fun candidate() =
        CompanyProcurementPerformancePeriodCandidate(
            UUID.randomUUID(),
            PublicProcurementPerformancePeriod(
                0,
                2026,
                PublicProcurementPerformancePeriodType.CURRENT_YTD,
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 8, 31),
            ),
            0,
        )

    private fun reservation(candidate: CompanyProcurementPerformancePeriodCandidate) =
        CompanyProcurementPerformancePeriodReservation(
            id = candidate.id,
            period = candidate.period,
            parentAttemptNo = 1,
            version = 1,
            leaseUntil = OffsetDateTime.parse("2026-08-15T12:01:00+09:00"),
        )

    private fun claim() =
        CompanyProfileEnrichmentStepClaim(
            stepId = UUID.randomUUID(),
            runId = UUID.randomUUID(),
            type = CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE,
            attemptCount = 1,
            leaseOwner = UUID.randomUUID(),
            triggerType = CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH,
            accountBusinessConnectionId = null,
            companyId = 1,
        )

    private companion object {
        val BUSINESS_NUMBER = CompanyProfileEnrichmentTargetBusinessNumber("1234567891")
    }
}
