package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * PostgreSQL 실시간 알림 listener의 연결 시도 상한을 관리한다.
 *
 * @property connectTimeout 전용 connection의 connect·login 전체 시도 상한. 1~10초의 초 단위 값이어야 한다.
 */
@ConfigurationProperties("mate.account-notification.realtime")
data class AccountNotificationRealtimeProperties(
    val connectTimeout: Duration = Duration.ofSeconds(2),
) {
    init {
        require(connectTimeout in MIN_CONNECT_TIMEOUT..MAX_CONNECT_TIMEOUT) {
            "계정 알림 실시간 listener 연결 제한시간은 1초 이상 10초 이하여야 합니다."
        }
        require(connectTimeout.toMillis() % 1_000L == 0L) {
            "계정 알림 실시간 listener 연결 제한시간은 초 단위여야 합니다."
        }
    }

    private companion object {
        val MIN_CONNECT_TIMEOUT: Duration = Duration.ofSeconds(1)
        val MAX_CONNECT_TIMEOUT: Duration = Duration.ofSeconds(10)
    }
}
