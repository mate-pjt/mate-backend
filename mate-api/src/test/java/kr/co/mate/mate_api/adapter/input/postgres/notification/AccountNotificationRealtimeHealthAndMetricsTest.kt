package kr.co.mate.mate_api.adapter.input.postgres.notification

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.health.contributor.Status

class AccountNotificationRealtimeHealthAndMetricsTest {
    @Test
    fun `health reports listener state without operational details`() {
        val health = AccountNotificationRealtimeHealthIndicator()

        assertThat(health.health().status).isEqualTo(Status.UNKNOWN)
        health.connecting()
        assertThat(health.health().status.code).isEqualTo("DEGRADED")
        health.listening()
        assertThat(health.health().status).isEqualTo(Status.UP)
        health.retrying()
        assertThat(health.health().status.code).isEqualTo("DEGRADED")
        assertThat(health.health().details).isEmpty()
    }

    @Test
    fun `metrics expose fixed counters and listening gauge without tags`() {
        val registry = SimpleMeterRegistry()
        val metrics = AccountNotificationRealtimeMetrics(registry)

        metrics.setListening(true)
        metrics.recordReceived()
        metrics.recordReconnect()
        metrics.recordMalformed()
        metrics.recordDeliveryFailure()

        assertThat(registry.get(AccountNotificationRealtimeMetrics.LISTENING_METRIC).gauge().value()).isOne()
        assertThat(registry.get(AccountNotificationRealtimeMetrics.RECEIVED_METRIC).counter().count()).isOne()
        assertThat(registry.get(AccountNotificationRealtimeMetrics.RECONNECT_METRIC).counter().count()).isOne()
        assertThat(registry.get(AccountNotificationRealtimeMetrics.MALFORMED_METRIC).counter().count()).isOne()
        assertThat(registry.get(AccountNotificationRealtimeMetrics.DELIVERY_FAILURE_METRIC).counter().count()).isOne()
        assertThat(registry.meters.flatMap { it.id.tags }).isEmpty()
    }
}
