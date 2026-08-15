package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class CompanyProfileWorkerMetricsTest {
    @Test
    fun `enrichment metrics는 bounded source status outcome attempt tag와 duration만 기록한다`() {
        val registry = SimpleMeterRegistry()
        val metrics = CompanyProfileWorkerMetrics(registry)

        metrics.recordEnrichmentStep(
            metrics.start(),
            CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT,
            CompanyProfileEnrichmentStepStatus.SUCCESS,
            CompanyProfileEnrichmentMetricOutcome.APPLIED,
            1,
        )
        metrics.recordEnrichmentStep(
            metrics.start(),
            CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES,
            null,
            CompanyProfileEnrichmentMetricOutcome.DISCARDED,
            2,
        )
        metrics.recordEnrichmentStep(
            metrics.start(),
            CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE,
            CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE,
            CompanyProfileEnrichmentMetricOutcome.EXCEPTION,
            3,
        )
        metrics.recordEnrichmentStep(
            metrics.start(),
            CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE,
            CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
            CompanyProfileEnrichmentMetricOutcome.RECOVERED,
            4,
        )

        assertThat(
            registry
                .get("mate.company.profile.enrichment.step.executions")
                .tags(
                    "step_type",
                    "G2B_CAPABILITY_REPORT",
                    "status",
                    "SUCCESS",
                    "outcome",
                    "applied",
                    "attempt",
                    "1",
                ).counter()
                .count(),
        ).isEqualTo(1.0)
        assertThat(registry.get("mate.company.profile.enrichment.step.duration").timers()).hasSize(4)
        assertAllowedTags(registry, "mate.company.profile.enrichment.step", STEP_TAGS)
        assertThat(registry.meters.joinToString { it.id.toString() }).doesNotContain(SENSITIVE_MARKER)
        assertThatThrownBy {
            metrics.recordEnrichmentStep(
                metrics.start(),
                CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT,
                CompanyProfileEnrichmentStepStatus.SUCCESS,
                CompanyProfileEnrichmentMetricOutcome.APPLIED,
                5,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `projection metrics는 page outcome과 처리 실패 row increment만 기록한다`() {
        val registry = SimpleMeterRegistry()
        val metrics = CompanyProfileWorkerMetrics(registry)

        metrics.recordProjectionPage(metrics.start(), CompanyProfileProjectionMetricOutcome.PROCESSED, 3, 2)
        metrics.recordProjectionPage(metrics.start(), CompanyProfileProjectionMetricOutcome.EXCEPTION)
        metrics.recordProjectionPage(metrics.start(), CompanyProfileProjectionMetricOutcome.RECOVERED)

        assertThat(
            registry
                .get("mate.company.profile.report.projection.rows")
                .tag("result", "processed")
                .counter()
                .count(),
        ).isEqualTo(3.0)
        assertThat(
            registry
                .get("mate.company.profile.report.projection.rows")
                .tag("result", "failed")
                .counter()
                .count(),
        ).isEqualTo(2.0)
        assertThat(registry.get("mate.company.profile.report.projection.pages").counters()).hasSize(3)
        assertThat(registry.get("mate.company.profile.report.projection.page.duration").timers()).hasSize(3)
        assertAllowedTags(registry, "mate.company.profile.report.projection.page", setOf("outcome"))
        assertAllowedTags(registry, "mate.company.profile.report.projection.rows", setOf("result"))
    }

    private fun assertAllowedTags(
        registry: SimpleMeterRegistry,
        namePrefix: String,
        allowedTags: Set<String>,
    ) {
        val tags =
            registry.meters
                .filter { it.id.name.startsWith(namePrefix) }
                .flatMap { meter -> meter.id.tags.map { it.key } }
                .toSet()
        assertThat(tags).isSubsetOf(allowedTags)
    }

    private companion object {
        const val SENSITIVE_MARKER = "1234567890-SECRET-RAW-AMOUNT"
        val STEP_TAGS = setOf("step_type", "status", "outcome", "attempt")
    }
}
