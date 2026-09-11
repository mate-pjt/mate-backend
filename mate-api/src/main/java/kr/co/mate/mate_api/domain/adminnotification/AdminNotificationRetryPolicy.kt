package kr.co.mate.mate_api.domain.adminnotification

import java.time.Duration

/** 같은 회차의 자동 재시도를 제한한다. 수동 재처리는 회차 시도만 초기화하고 누적 시도는 보존한다. */
object AdminNotificationRetryPolicy {
    const val MAX_ATTEMPTS: Int = 5

    /**
     * 실패한 현재 시도 뒤 다시 처리할 대기시간을 계산한다. 처리권 만료도 같은 시도 한도를 적용한다.
     * @param attemptCount 현재 회차에서 이미 확보한 처리권 횟수로 1부터 5까지다.
     * @return 30초부터 증가하는 대기시간. 5회째이면 자동 재시도를 종료하므로 null이다.
     * @throws IllegalArgumentException 시도 횟수가 회차 범위를 벗어난 경우
     */
    fun delayAfterFailure(attemptCount: Int): Duration? {
        require(attemptCount in 1..MAX_ATTEMPTS)
        if (attemptCount == MAX_ATTEMPTS) return null
        return Duration.ofSeconds(minOf(30L shl (attemptCount - 1), 300L))
    }
}
