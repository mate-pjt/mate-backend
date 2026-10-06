package kr.co.mate.mate_api.adapter.out.airflow

import java.time.Duration

/** 벽시계 보정과 무관하게 인증 대기부터 응답 완료까지의 남은 시간을 공유한다. */
internal class AirflowRequestDeadline private constructor(
    private val startedAt: Long,
    private val budgetNanos: Long,
    private val nanoTime: () -> Long,
) {
    /** 남은 나노초를 반환하며 마감 시각과 그 이후에는 새 I/O를 허용하지 않는다. */
    internal fun remainingNanos(): Long = (budgetNanos - (nanoTime() - startedAt)).coerceAtLeast(0)

    /** 마감 전 남은 시간을 HTTP 제한에 사용하며, 이미 끝났으면 안전한 일시 실패로 종료한다. */
    internal fun remainingDuration(): Duration {
        val remaining = remainingNanos()
        if (remaining == 0L) throw AirflowAuthException(AirflowAuthFailure.TRANSIENT)
        return Duration.ofNanos(remaining)
    }

    /** 부모의 마감은 연장하지 않고 이번 발급에 허용할 최대 시간만 추가로 제한한다. */
    internal fun limitedTo(maximum: Duration): AirflowRequestDeadline {
        val now = nanoTime()
        val remaining = (budgetNanos - (now - startedAt)).coerceAtLeast(0)
        return AirflowRequestDeadline(now, minOf(remaining, maximum.toNanos()), nanoTime)
    }

    internal companion object {
        /** 지정된 경과 시간만 허용한다. 테스트는 단조 증가 시간 원천을 교체할 수 있다. */
        internal fun after(
            duration: Duration,
            nanoTime: () -> Long = System::nanoTime,
        ): AirflowRequestDeadline {
            require(!duration.isNegative && !duration.isZero) { "Airflow deadline must be positive" }
            return AirflowRequestDeadline(nanoTime(), duration.toNanos(), nanoTime)
        }
    }
}
