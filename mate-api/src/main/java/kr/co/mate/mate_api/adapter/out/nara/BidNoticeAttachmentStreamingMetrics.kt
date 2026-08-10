package kr.co.mate.mate_api.adapter.out.nara

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import org.springframework.stereotype.Component
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** 첨부파일 원천 연결의 활성 수, 전송 시간과 원천 길이 불일치를 낮은 cardinality 지표로 기록한다. */
@Component
class BidNoticeAttachmentStreamingMetrics(
    private val meterRegistry: MeterRegistry,
) {
    private val activeStreams = AtomicInteger()
    private val lengthMismatchCounter =
        Counter
            .builder(LENGTH_MISMATCH_METRIC)
            .description("나라장터 첨부파일의 Content-Length와 실제 본문 길이가 다른 횟수")
            .register(meterRegistry)
    private val successDuration = durationTimer(OUTCOME_SUCCESS)
    private val failureDuration = durationTimer(OUTCOME_FAILURE)

    init {
        Gauge
            .builder(ACTIVE_STREAM_METRIC, activeStreams) { count -> count.get().toDouble() }
            .description("현재 열려 있는 나라장터 첨부파일 원천 stream 수")
            .register(meterRegistry)
    }

    /** 검증을 마친 원천 연결의 활성 수를 올리고 닫힐 때까지의 관찰 세션을 반환한다. */
    internal fun opened(): StreamObservation {
        val sample = Timer.start(meterRegistry)
        activeStreams.incrementAndGet()
        return StreamObservation(this, sample)
    }

    /** OpenedContent를 만들기 전에 발견한 원천 길이 불일치를 기록한다. */
    internal fun recordLengthMismatch() {
        lengthMismatchCounter.increment()
    }

    private fun close(
        sample: Timer.Sample,
        successful: Boolean,
    ) {
        activeStreams.decrementAndGet()
        sample.stop(if (successful) successDuration else failureDuration)
    }

    private fun durationTimer(outcome: String): Timer =
        Timer
            .builder(DURATION_METRIC)
            .description("나라장터 첨부파일 원천 stream 보유 시간")
            .tag(OUTCOME_TAG, outcome)
            .register(meterRegistry)

    /** 하나의 원천 stream이 닫힐 때 활성 수와 전송 결과를 정확히 한 번 확정한다. */
    internal class StreamObservation internal constructor(
        private val metrics: BidNoticeAttachmentStreamingMetrics,
        private val sample: Timer.Sample,
    ) {
        private val closed = AtomicBoolean(false)
        private val lengthMismatchRecorded = AtomicBoolean(false)

        /** 같은 stream에서 발견된 원천 길이 불일치를 한 번만 기록한다. */
        fun recordLengthMismatch() {
            if (lengthMismatchRecorded.compareAndSet(false, true)) metrics.recordLengthMismatch()
        }

        /** 중복 close에도 활성 수 감소와 duration 기록을 한 번만 수행한다. */
        fun close(successful: Boolean) {
            if (closed.compareAndSet(false, true)) metrics.close(sample, successful)
        }
    }

    private companion object {
        const val ACTIVE_STREAM_METRIC = "mate.bid.notice.attachment.stream.active"
        const val LENGTH_MISMATCH_METRIC = "mate.bid.notice.attachment.stream.length_mismatch"
        const val DURATION_METRIC = "mate.bid.notice.attachment.stream.duration"
        const val OUTCOME_TAG = "outcome"
        const val OUTCOME_SUCCESS = "success"
        const val OUTCOME_FAILURE = "failure"
    }
}
