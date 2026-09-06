package kr.co.mate.mate_api.application.port.out.biddeadlinereminder

/** 애플리케이션이 트랜잭션 시작 전에 만든 단조 시계 예산이다. 업무 Clock의 보정·고정 여부와 독립적이다. */
class BidDeadlineReminderDbBudget(
    val timeoutMillis: Long,
    val lockTimeoutMillis: Long,
) {
    private val startedAt = System.nanoTime()

    /**
     * 연결 획득과 앞선 쿼리에 쓴 시간을 제외한 예산을 반환한다.
     * @return 양의 남은 밀리초. 매 SQL 실행 전에 다시 읽어 여러 쿼리가 제한을 누적 초과하지 않게 한다.
     * @throws IllegalStateException 예산이 소진되면 현재 묶음을 중단하고 롤백하도록 실패한다.
     */
    fun remainingMillis(): Long {
        val remaining = timeoutMillis - (System.nanoTime() - startedAt) / 1_000_000
        check(remaining > 0) { "마감 알림 transaction 시간 예산이 소진됐습니다." }
        return remaining
    }
}
