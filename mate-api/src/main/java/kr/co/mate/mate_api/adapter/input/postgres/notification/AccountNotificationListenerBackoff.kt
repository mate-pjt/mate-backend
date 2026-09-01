package kr.co.mate.mate_api.adapter.input.postgres.notification

import java.time.Duration

/** listener 연결 실패 사이의 대기를 1초부터 두 배씩 늘리되 운영 상한 30초로 제한한다. */
internal class AccountNotificationListenerBackoff {
    private var nextDelaySeconds = INITIAL_DELAY_SECONDS

    /**
     * 이번 실패 뒤 적용할 대기를 반환하고 다음 실패의 대기를 증가시킨다.
     *
     * @return 1초부터 시작해 최대 30초인 현재 재연결 대기
     */
    fun nextDelay(): Duration {
        val delay = Duration.ofSeconds(nextDelaySeconds)
        nextDelaySeconds = (nextDelaySeconds * 2).coerceAtMost(MAX_DELAY_SECONDS)
        return delay
    }

    /** LISTEN이 성공하면 다음 연결 실패가 다시 1초 대기부터 시작하도록 초기화한다. */
    fun reset() {
        nextDelaySeconds = INITIAL_DELAY_SECONDS
    }

    private companion object {
        const val INITIAL_DELAY_SECONDS = 1L
        const val MAX_DELAY_SECONDS = 30L
    }
}
