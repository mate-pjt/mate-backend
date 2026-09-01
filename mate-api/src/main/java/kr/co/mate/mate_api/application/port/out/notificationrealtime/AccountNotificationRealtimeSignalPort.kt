package kr.co.mate.mate_api.application.port.out.notificationrealtime

/** 계정 알림 변경을 현재 인스턴스에 연결된 사용자 session으로 전달하는 출력 경계다. */
interface AccountNotificationRealtimeSignalPort {
    /**
     * 수신 계정에게 알림 내용을 포함하지 않은 재조회 신호를 전달한다.
     *
     * @param signal 신호를 받을 계정 식별자만 담은 알림 변경 신호
     */
    fun publish(signal: AccountNotificationRealtimeSignal)
}

/**
 * client가 알림 원본을 다시 조회하도록 알리는 최소 신호다.
 *
 * @property accountId 변경된 알림을 소유해 실시간 신호를 받을 계정의 양수 식별자
 */
data class AccountNotificationRealtimeSignal(
    val accountId: Long,
)
