package kr.co.mate.mate_api.domain.matchedbidemail

import java.time.Instant

/** 명확한 일시 미접수만 초기 포함3회 이내 재시도한다. 접수 불확실성보다 중복 방지를 우선한다. */
class MatchedBidEmailRetryPolicy {
    /**
     * 종료한 외부 시도의 결과로 다음 상태와 재시도 시각을 결정한다.
     * @param outcome 메일 서버의 확인 가능한 접수 결과
     * @param attemptNo 이번 외부 호출의 번호. 초기 호출은1이며 최대3이다.
     * @param now 결과를 처리하는 주입 Clock 시각
     * @param window 호출이 속한 고정 회차. 다음 회차부터는 옛 호출을 다시 시작하지 않는다.
     * @return 접수 성공은 SENT, 불명확은 UNKNOWN. 재시도는30초·2분 뒤이며 만료 시각 이상이면 FAILED다.
     * @throws IllegalArgumentException 시도번호가1~3 밖이면 내부 호출 계약 위반
     */
    fun decide(
        outcome: MatchedBidEmailSendOutcome,
        attemptNo: Int,
        now: Instant,
        window: MatchedBidEmailWindow,
    ): MatchedBidEmailRetryDecision {
        require(attemptNo in 1..3) { "메일 시도번호는 1~3이어야 합니다." }
        return when (outcome) {
            MatchedBidEmailSendOutcome.ACCEPTED -> MatchedBidEmailRetryDecision(MatchedBidEmailJobStatus.SENT)
            MatchedBidEmailSendOutcome.UNKNOWN -> MatchedBidEmailRetryDecision(MatchedBidEmailJobStatus.UNKNOWN)
            MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED -> MatchedBidEmailRetryDecision(MatchedBidEmailJobStatus.FAILED)
            MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED -> {
                // 아직 접수되지 않았어도 다음 회차까지 밀린 추천은 새로 발송하지 않는다.
                val next = now.plusSeconds(if (attemptNo == 1) 30 else 120)
                if (attemptNo < 3 && window.canStartAt(now) && next.isBefore(window.expiresAt)) {
                    MatchedBidEmailRetryDecision(MatchedBidEmailJobStatus.RETRY_WAIT, next)
                } else {
                    MatchedBidEmailRetryDecision(MatchedBidEmailJobStatus.FAILED)
                }
            }
        }
    }
}

/**
 * 외부 결과 처리 후 상태와 다음 시각이다. nextAttemptAt=null이면 자동 재시도하지 않는다.
 * 재시도 상태에만 다음 시각을 허용하여 접수 성공·불명확 결과가 예약 발송으로 해석되지 않게 한다.
 * 외부 결과가 아닌 상태나 모순된 다음 시각은 생성 시 IllegalArgumentException으로 거부한다.
 */
data class MatchedBidEmailRetryDecision(
    val status: MatchedBidEmailJobStatus,
    val nextAttemptAt: Instant? = null,
) {
    init {
        require(
            status in
                setOf(
                    MatchedBidEmailJobStatus.SENT,
                    MatchedBidEmailJobStatus.UNKNOWN,
                    MatchedBidEmailJobStatus.FAILED,
                    MatchedBidEmailJobStatus.RETRY_WAIT,
                ),
        )
        require((status == MatchedBidEmailJobStatus.RETRY_WAIT) == (nextAttemptAt != null))
    }
}
