package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentPolicy
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit

/** 식별값 없이 enum과 bounded attempt만 사용하는 profile worker 계측기다. */
@Component
class CompanyProfileWorkerMetrics(
    private val meterRegistry: MeterRegistry,
) {
    /** monotonic registry clock으로 worker 처리 시간을 측정한다. */
    fun start(): Timer.Sample = Timer.start(meterRegistry)

    /** source step의 실제 반영·폐기·예외·복구 결과와 전체 처리 시간을 기록한다. */
    fun recordEnrichmentStep(
        sample: Timer.Sample,
        stepType: CompanyProfileEnrichmentStepType,
        status: CompanyProfileEnrichmentStepStatus?,
        outcome: CompanyProfileEnrichmentMetricOutcome,
        attemptCount: Int,
    ): Long {
        require(attemptCount in 1..CompanyProfileEnrichmentPolicy.MAX_ATTEMPTS)
        val tags =
            arrayOf(
                "step_type",
                stepType.name,
                "status",
                status?.name ?: NO_STATUS,
                "outcome",
                outcome.tagValue,
                "attempt",
                attemptCount.toString(),
            )
        meterRegistry.counter(ENRICHMENT_COUNTER, *tags).increment()
        return sample.stop(meterRegistry.timer(ENRICHMENT_TIMER, *tags)).toMillis()
    }

    /** report projection page 결과와 commit된 page의 처리·실패 row 수를 기록한다. */
    fun recordProjectionPage(
        sample: Timer.Sample,
        outcome: CompanyProfileProjectionMetricOutcome,
        processedRowCount: Int = 0,
        failedRowCount: Int = 0,
    ): Long {
        require(processedRowCount >= 0 && failedRowCount >= 0)
        val outcomeTags = arrayOf("outcome", outcome.tagValue)
        meterRegistry.counter(PROJECTION_PAGE_COUNTER, *outcomeTags).increment()
        meterRegistry.counter(PROJECTION_ROW_COUNTER, "result", "processed").increment(processedRowCount.toDouble())
        meterRegistry.counter(PROJECTION_ROW_COUNTER, "result", "failed").increment(failedRowCount.toDouble())
        return sample.stop(meterRegistry.timer(PROJECTION_PAGE_TIMER, *outcomeTags)).toMillis()
    }

    private fun Long.toMillis(): Long = TimeUnit.NANOSECONDS.toMillis(this)

    private companion object {
        const val NO_STATUS = "NONE"
        const val ENRICHMENT_COUNTER = "mate.company.profile.enrichment.step.executions"
        const val ENRICHMENT_TIMER = "mate.company.profile.enrichment.step.duration"
        const val PROJECTION_PAGE_COUNTER = "mate.company.profile.report.projection.pages"
        const val PROJECTION_PAGE_TIMER = "mate.company.profile.report.projection.page.duration"
        const val PROJECTION_ROW_COUNTER = "mate.company.profile.report.projection.rows"
    }
}

/** enrichment 처리 결과 metric의 고정 low-cardinality 값이다. */
enum class CompanyProfileEnrichmentMetricOutcome(
    val tagValue: String,
) {
    APPLIED("applied"),
    DISCARDED("discarded"),
    EXCEPTION("exception"),
    RECOVERED("recovered"),
}

/** report projection page metric의 고정 low-cardinality 값이다. */
enum class CompanyProfileProjectionMetricOutcome(
    val tagValue: String,
) {
    PROCESSED("processed"),
    DISCARDED("discarded"),
    EXCEPTION("exception"),
    RECOVERED("recovered"),
}
