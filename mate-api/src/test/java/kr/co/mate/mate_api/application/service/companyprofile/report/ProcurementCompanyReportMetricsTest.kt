package kr.co.mate.mate_api.application.service.companyprofile.report

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ProcurementCompanyReportMetricsTest {
    @Test
    fun `report metrics는 outcome duration과 row count만 기록한다`() {
        val registry = SimpleMeterRegistry()
        val metrics = ProcurementCompanyReportMetrics(registry)
        val summary = ProcurementCompanyReportIngestionSummary(10, 6, 2, 2, 4, 5)

        metrics.record(metrics.start(), ProcurementCompanyReportMetricOutcome.PROCESSED, summary)
        metrics.record(metrics.start(), ProcurementCompanyReportMetricOutcome.REPLAYED)
        metrics.record(metrics.start(), ProcurementCompanyReportMetricOutcome.REJECTED)
        metrics.record(metrics.start(), ProcurementCompanyReportMetricOutcome.FAILED)

        assertThat(registry.get("mate.procurement.company.report.ingests").counters()).hasSize(4)
        assertThat(registry.get("mate.procurement.company.report.ingest.duration").timers()).hasSize(4)
        assertThat(
            registry
                .get("mate.procurement.company.report.rows")
                .tag("result", "success")
                .counter()
                .count(),
        ).isEqualTo(6.0)
        assertThat(
            registry
                .get("mate.procurement.company.report.rows")
                .tag("result", "failure")
                .counter()
                .count(),
        ).isEqualTo(2.0)
        assertThat(
            registry
                .get("mate.procurement.company.report.rows")
                .tag("result", "duplicate")
                .counter()
                .count(),
        ).isEqualTo(2.0)
        assertThat(
            registry.meters
                .flatMap { meter -> meter.id.tags.map { it.key } }
                .toSet(),
        ).isSubsetOf("outcome", "result")
        assertThat(registry.meters.joinToString { it.id.toString() })
            .doesNotContain("business-number", "raw-report-row", "full-digest", "99999999999999999999")
    }
}
