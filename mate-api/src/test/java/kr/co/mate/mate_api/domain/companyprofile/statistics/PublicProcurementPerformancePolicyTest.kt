package kr.co.mate.mate_api.domain.companyprofile.statistics

import kr.co.mate.mate_api.application.port.out.companyprofile.BindReusableProcurementPerformanceObservationsCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.ReusableProcurementPerformanceObservation
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

class PublicProcurementPerformancePolicyTest {
    @Test
    fun `run createdAt 서울 월 기준으로 YTD와 직전 완료연도 다섯 개를 고정한다`() {
        val periods = PublicProcurementPerformancePolicy.periods(OffsetDateTime.parse("2026-08-31T16:00:00Z"))

        assertThat(periods).hasSize(6)
        assertThat(periods.map { it.ordinal }).containsExactly(0, 1, 2, 3, 4, 5)
        assertThat(periods.map { it.basisYear }).containsExactly(2026, 2025, 2024, 2023, 2022, 2021)
        assertThat(periods.first().start.toString()).isEqualTo("2026-01-01")
        assertThat(periods.first().end.toString()).isEqualTo("2026-09-30")
        assertThat(periods.drop(1).all { it.end.monthValue == 12 && it.end.dayOfMonth == 31 }).isTrue()
    }

    @Test
    fun `1월 run은 현재연도 1월 YTD 한 기간을 만든다`() {
        val current = PublicProcurementPerformancePolicy.periods(OffsetDateTime.parse("2027-01-01T00:00:00+09:00")).first()

        assertThat(current.start.toString()).isEqualTo("2027-01-01")
        assertThat(current.end.toString()).isEqualTo("2027-01-31")
    }

    @Test
    fun `성공과 no data 혼합은 SUCCESS이고 여섯 no data는 NO_DATA다`() {
        val mixed =
            PublicProcurementPerformancePolicy.aggregate(
                listOf(PublicProcurementPerformancePeriodStatus.SUCCESS) +
                    List(5) { PublicProcurementPerformancePeriodStatus.NO_DATA },
                1,
            )
        val empty = PublicProcurementPerformancePolicy.aggregate(List(6) { PublicProcurementPerformancePeriodStatus.NO_DATA }, 1)

        assertThat(mixed.status).isEqualTo(CompanyProfileEnrichmentStepStatus.SUCCESS)
        assertThat(empty.status).isEqualTo(CompanyProfileEnrichmentStepStatus.NO_DATA)
    }

    @Test
    fun `attempt 4 pending과 transient는 retry exhausted permanent로 변환한다`() {
        val aggregation =
            PublicProcurementPerformancePolicy.aggregate(
                listOf(
                    PublicProcurementPerformancePeriodStatus.SUCCESS,
                    PublicProcurementPerformancePeriodStatus.PENDING,
                    PublicProcurementPerformancePeriodStatus.TRANSIENT_FAILURE,
                    PublicProcurementPerformancePeriodStatus.NO_DATA,
                    PublicProcurementPerformancePeriodStatus.NO_DATA,
                    PublicProcurementPerformancePeriodStatus.NO_DATA,
                ),
                4,
            )

        assertThat(aggregation.status).isEqualTo(CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE)
        assertThat(aggregation.retryExhaustedOrdinals).containsExactly(1, 2)
        assertThat(aggregation.failureCategory).isEqualTo(PublicProcurementPerformancePolicy.RETRY_EXHAUSTED_CATEGORY)
    }

    @Test
    fun `identity mismatch는 결정된 다른 period보다 우선한다`() {
        val aggregation =
            PublicProcurementPerformancePolicy.aggregate(
                listOf(PublicProcurementPerformancePeriodStatus.IDENTITY_MISMATCH) +
                    List(5) { PublicProcurementPerformancePeriodStatus.SUCCESS },
                1,
            )

        assertThat(aggregation.status).isEqualTo(CompanyProfileEnrichmentStepStatus.IDENTITY_MISMATCH)
    }

    @Test
    fun `period는 ordinal별 current와 completed exact 달력 shape만 허용한다`() {
        assertThrows<IllegalArgumentException> {
            PublicProcurementPerformancePeriod(
                ordinal = 0,
                basisYear = 2026,
                type = PublicProcurementPerformancePeriodType.COMPLETED_YEAR,
                start = LocalDate.of(2026, 1, 1),
                end = LocalDate.of(2026, 12, 31),
            )
        }
        assertThrows<IllegalArgumentException> {
            PublicProcurementPerformancePeriod(
                ordinal = 1,
                basisYear = 2025,
                type = PublicProcurementPerformancePeriodType.COMPLETED_YEAR,
                start = LocalDate.of(2025, 1, 2),
                end = LocalDate.of(2025, 12, 31),
            )
        }
    }

    @Test
    fun `reuse command는 완료연도 ordinal만 중복 없이 허용한다`() {
        val observationId = UUID.randomUUID()

        assertThrows<IllegalArgumentException> {
            reusableCommand(
                ReusableProcurementPerformanceObservation(0, observationId),
            )
        }
        assertThrows<IllegalArgumentException> {
            reusableCommand(
                ReusableProcurementPerformanceObservation(1, observationId),
                ReusableProcurementPerformanceObservation(1, UUID.randomUUID()),
            )
        }
    }

    private fun reusableCommand(vararg observations: ReusableProcurementPerformanceObservation) =
        BindReusableProcurementPerformanceObservationsCommand(
            stepId = UUID.randomUUID(),
            parentAttemptNo = 1,
            observations = observations.toList(),
            now = OffsetDateTime.now(),
        )
}
