package kr.co.mate.mate_api.adapter.out.websocket.notification

import kr.co.mate.mate_api.application.port.out.notificationrealtime.AccountNotificationRealtimeSignal
import kr.co.mate.mate_api.application.port.out.notificationrealtime.AccountNotificationRealtimeSignalPort
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.stereotype.Component

/** 계정 알림 변경을 현재 인스턴스의 해당 계정 WebSocket session들에 최소 STOMP message로 전달한다. */
@Component
class AccountNotificationRealtimeWebSocketAdapter(
    private val messagingTemplate: SimpMessagingTemplate,
) : AccountNotificationRealtimeSignalPort {
    /**
     * account ID는 user destination routing에만 사용하고 client payload에는 알림 변경 종류만 담는다.
     *
     * @param signal 신호를 받을 계정 식별자만 담은 application 알림 변경 신호
     */
    override fun publish(signal: AccountNotificationRealtimeSignal) {
        messagingTemplate.convertAndSendToUser(
            signal.accountId.toString(),
            DESTINATION,
            AccountNotificationChangedMessage(),
        )
    }

    internal companion object {
        const val DESTINATION = "/queue/notification-changes"
    }
}

/**
 * 알림 원본과 개수를 포함하지 않고 REST 재조회 필요만 알리는 STOMP payload다.
 *
 * @property type client가 알림 변경 신호를 식별하는 고정 문자열
 */
data class AccountNotificationChangedMessage(
    val type: String = NOTIFICATION_CHANGED,
) {
    private companion object {
        const val NOTIFICATION_CHANGED = "NOTIFICATION_CHANGED"
    }
}
