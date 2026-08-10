package kr.co.mate.mate_api.adapter.out.nara

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class BidNoticeAttachmentStreamingMetricsTest {
    @Test
    @DisplayName("stream 관찰 시작과 성공 종료는 활성 수와 성공 시간을 정확히 한 번 기록한다")
    fun opened_successfulClose_recordsActiveGaugeAndSuccessOnce() {
        val registry = SimpleMeterRegistry()
        val observation = BidNoticeAttachmentStreamingMetrics(registry).opened()

        assertThat(activeStreams(registry)).isOne()

        observation.close(successful = true)
        observation.close(successful = false)

        assertThat(activeStreams(registry)).isZero()
        assertThat(durationCount(registry, "success")).isOne()
        assertThat(durationCount(registry, "failure")).isZero()
    }

    @Test
    @DisplayName("동시에 중복 종료해도 활성 수와 실패 시간은 한 번만 기록한다")
    fun close_concurrentDuplicates_recordsFailureOnceWithoutNegativeGauge() {
        val registry = SimpleMeterRegistry()
        val observation = BidNoticeAttachmentStreamingMetrics(registry).opened()
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(8)

        try {
            val futures =
                (1..16).map {
                    executor.submit {
                        start.await()
                        observation.close(successful = false)
                    }
                }
            start.countDown()
            futures.forEach { it.get() }
        } finally {
            executor.shutdownNow()
        }

        assertThat(activeStreams(registry)).isZero()
        assertThat(durationCount(registry, "success")).isZero()
        assertThat(durationCount(registry, "failure")).isOne()
    }

    @Test
    @DisplayName("같은 stream의 길이 불일치는 중복 발견돼도 한 번만 기록한다")
    fun recordLengthMismatch_sameObservation_recordsOnce() {
        val registry = SimpleMeterRegistry()
        val observation = BidNoticeAttachmentStreamingMetrics(registry).opened()

        observation.recordLengthMismatch()
        observation.recordLengthMismatch()
        observation.close(successful = false)

        assertThat(lengthMismatchCount(registry)).isOne()
    }

    @Test
    @DisplayName("stream 지표는 고정 outcome 외의 고 cardinality tag를 만들지 않는다")
    fun meters_registered_useOnlyFixedOutcomeTags() {
        val registry = SimpleMeterRegistry()
        val metrics = BidNoticeAttachmentStreamingMetrics(registry)

        metrics.opened().close(successful = true)

        assertThat(registry.meters.map { it.id.name })
            .containsOnly(ACTIVE_STREAM_METRIC, LENGTH_MISMATCH_METRIC, DURATION_METRIC)
        assertThat(
            registry.meters
                .flatMap { it.id.tags }
                .map { it.key }
                .distinct(),
        ).containsOnly("outcome")
        assertThat(
            registry.meters
                .flatMap { it.id.tags }
                .map { it.value }
                .distinct(),
        ).containsExactlyInAnyOrder("success", "failure")
    }

    private fun activeStreams(registry: SimpleMeterRegistry): Double = registry.get(ACTIVE_STREAM_METRIC).gauge().value()

    private fun durationCount(
        registry: SimpleMeterRegistry,
        outcome: String,
    ): Long =
        registry
            .get(DURATION_METRIC)
            .tag("outcome", outcome)
            .timer()
            .count()

    private fun lengthMismatchCount(registry: SimpleMeterRegistry): Double = registry.get(LENGTH_MISMATCH_METRIC).counter().count()

    private companion object {
        const val ACTIVE_STREAM_METRIC = "mate.bid.notice.attachment.stream.active"
        const val LENGTH_MISMATCH_METRIC = "mate.bid.notice.attachment.stream.length_mismatch"
        const val DURATION_METRIC = "mate.bid.notice.attachment.stream.duration"
    }
}
