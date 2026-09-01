package kr.co.mate.mate_api.adapter.input.postgres.notification

import org.springframework.boot.health.contributor.Health
import org.springframework.boot.health.contributor.HealthIndicator
import org.springframework.stereotype.Component
import java.util.concurrent.atomic.AtomicReference

/** 계정 알림 listener 상태를 식별자나 연결 상세 없이 별도 health contributor로 제공한다. */
@Component
class AccountNotificationRealtimeHealthIndicator : HealthIndicator {
    private val state = AtomicReference(AccountNotificationRealtimeListenerState.STOPPED)

    internal fun connecting() = state.set(AccountNotificationRealtimeListenerState.CONNECTING)

    internal fun listening() = state.set(AccountNotificationRealtimeListenerState.LISTENING)

    internal fun retrying() = state.set(AccountNotificationRealtimeListenerState.RETRY_WAIT)

    internal fun stopped() = state.set(AccountNotificationRealtimeListenerState.STOPPED)

    /**
     * 현재 listener 연결 상태만 반환하며 계정 ID, payload, DB 주소와 오류 상세는 포함하지 않는다.
     *
     * @return 수신 중이면 UP, 연결·재시도 중이면 DEGRADED, 정지 상태면 UNKNOWN
     */
    override fun health(): Health =
        when (state.get()) {
            AccountNotificationRealtimeListenerState.LISTENING -> Health.up().build()
            AccountNotificationRealtimeListenerState.CONNECTING,
            AccountNotificationRealtimeListenerState.RETRY_WAIT,
            -> Health.status(DEGRADED_STATUS).build()
            AccountNotificationRealtimeListenerState.STOPPED -> Health.unknown().build()
        }

    private companion object {
        const val DEGRADED_STATUS = "DEGRADED"
    }
}

internal enum class AccountNotificationRealtimeListenerState {
    STOPPED,
    CONNECTING,
    LISTENING,
    RETRY_WAIT,
}
