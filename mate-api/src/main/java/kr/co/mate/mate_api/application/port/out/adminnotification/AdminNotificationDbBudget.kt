package kr.co.mate.mate_api.application.port.out.adminnotification

/** 이 기능의 거래에 사용할 단조 시계 예산이다. wall-clock 보정이 SQL 실행 한도를 늘리지 않는다. */
class AdminNotificationDbBudget(
    private val timeoutMillis: Long,
    val lockTimeoutMillis: Long,
) {
    private val startedAt = System.nanoTime()

    /**
     * 거래 시작 뒤 소비한 시간을 제외한 SQL 예산을 반환한다.
     * @return 호출자가 지정한 거래 예산 중 남은 양수 밀리초
     * @throws IllegalStateException 앞선 조회나 연결 대기로 예산이 소진된 경우
     */
    fun remainingMillis(): Long {
        val remaining = timeoutMillis - (System.nanoTime() - startedAt) / 1_000_000
        check(remaining > 0) { "관리자 알림 거래 시간 예산이 소진됐습니다." }
        return remaining
    }
}
