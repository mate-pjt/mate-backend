package kr.co.mate.mate_api.application.service.companyprofile.report

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit

/** 보고서 식별값과 원문 없이 ingest 결과·시간·row count만 기록한다. */
@Component
class ProcurementCompanyReportMetrics(
    private val meterRegistry: MeterRegistry,
) {
    /** monotonic registry clock으로 전체 ingest 시간을 측정한다. */
    fun start(): Timer.Sample = Timer.start(meterRegistry)

    /** terminal ingest outcome과 실제 처리 summary를 low-cardinality metric으로 기록한다. */
    fun record(
        sample: Timer.Sample,
        outcome: ProcurementCompanyReportMetricOutcome,
        summary: ProcurementCompanyReportIngestionSummary? = null,
    ): Long {
        val outcomeTags = arrayOf("outcome", outcome.tagValue)
        meterRegistry.counter(INGEST_COUNTER, *outcomeTags).increment()
        summary?.let {
            meterRegistry.counter(ROW_COUNTER, "result", "success").increment(it.successRowCount.toDouble())
            meterRegistry.counter(ROW_COUNTER, "result", "failure").increment(it.failureRowCount.toDouble())
            meterRegistry.counter(ROW_COUNTER, "result", "duplicate").increment(it.duplicateRowCount.toDouble())
        }
        return TimeUnit.NANOSECONDS.toMillis(sample.stop(meterRegistry.timer(INGEST_TIMER, *outcomeTags)))
    }

    private companion object {
        const val INGEST_COUNTER = "mate.procurement.company.report.ingests"
        const val INGEST_TIMER = "mate.procurement.company.report.ingest.duration"
        const val ROW_COUNTER = "mate.procurement.company.report.rows"
    }
}

/** 보고서 ingest metric의 고정 low-cardinality 결과다. */
enum class ProcurementCompanyReportMetricOutcome(
    val tagValue: String,
) {
    PROCESSED("processed"),
    REPLAYED("replayed"),
    REJECTED("rejected"),
    FAILED("failed"),
}
