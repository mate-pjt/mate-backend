package kr.co.mate.mate_api.adapter.input.postgres.notification

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.stereotype.Component
import java.util.concurrent.atomic.AtomicBoolean

/** 계정이나 payload를 tag로 남기지 않고 실시간 알림 listener의 연결·처리 결과를 집계한다. */
@Component
class AccountNotificationRealtimeMetrics(
    meterRegistry: MeterRegistry,
) {
    private val listening = AtomicBoolean(false)
    private val receivedCounter = counter(meterRegistry, RECEIVED_METRIC, "유효한 계정 알림 변경 신호 수")
    private val reconnectCounter = counter(meterRegistry, RECONNECT_METRIC, "PostgreSQL listener 재연결 대기 횟수")
    private val malformedCounter = counter(meterRegistry, MALFORMED_METRIC, "형식이 올바르지 않아 무시한 신호 수")
    private val deliveryFailureCounter = counter(meterRegistry, DELIVERY_FAILURE_METRIC, "application 전달 실패 신호 수")

    init {
        Gauge
            .builder(LISTENING_METRIC, listening) { state -> if (state.get()) 1.0 else 0.0 }
            .description("PostgreSQL 계정 알림 channel을 현재 수신 중이면 1")
            .register(meterRegistry)
    }

    internal fun setListening(value: Boolean) = listening.set(value)

    internal fun recordReceived() = receivedCounter.increment()

    internal fun recordReconnect() = reconnectCounter.increment()

    internal fun recordMalformed() = malformedCounter.increment()

    internal fun recordDeliveryFailure() = deliveryFailureCounter.increment()

    private fun counter(
        meterRegistry: MeterRegistry,
        name: String,
        description: String,
    ): Counter =
        Counter
            .builder(name)
            .description(description)
            .register(meterRegistry)

    internal companion object {
        const val LISTENING_METRIC = "mate.account.notification.realtime.listener.listening"
        const val RECEIVED_METRIC = "mate.account.notification.realtime.listener.received"
        const val RECONNECT_METRIC = "mate.account.notification.realtime.listener.reconnects"
        const val MALFORMED_METRIC = "mate.account.notification.realtime.listener.malformed"
        const val DELIVERY_FAILURE_METRIC = "mate.account.notification.realtime.listener.delivery_failures"
    }
}
