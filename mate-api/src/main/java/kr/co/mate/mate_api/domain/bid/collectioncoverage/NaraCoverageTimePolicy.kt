package kr.co.mate.mate_api.domain.bid.collectioncoverage

import java.time.Instant
import java.time.temporal.ChronoUnit

/** 확인 가능 경계와 미래 시작은 원천 API가 표현할 수 있는 분 단위다. */
data class NaraCoverageTimeBoundaries(
    val eligibleCutoff: Instant,
    val futureStart: Instant,
)

/** 끝나지 않은 분을 성공 범위에 넣지 않고 유예/대기로 남기는 시간 정책이다. */
object NaraCoverageTimePolicy {
    /**
     * 범위가 끝난 뒤 실제 서버가 확정한 증거만 사용한다. 미래 선조회가 나중에 성공으로 바뀌면 안 된다.
     * @param window 해당 인증이 주장하는 반개구간
     * @param verifiedAt 저장된 그룹 인증 확정 시각
     * @param asOf 이번 조회의 서버 기준 시각
     * @return 범위 종료 이후이면서 조회 기준 이전의 인증이면 true, 선조회나 아직 미래인 인증이면 false다.
     */
    fun isProofUsable(
        window: NaraCoverageInterval,
        verifiedAt: Instant,
        asOf: Instant,
    ): Boolean = verifiedAt >= window.endExclusive && verifiedAt <= asOf

    /**
     * 원천에 질의 가능한 완료된 분까지 확인 대상으로 삼는다.
     * 현재 분의 이미 지난 일부를 미래라 부르지 않도록 미래 시작은 다음 분으로 올린다.
     * @param asOf 서버가 관찰한 원래 시각(소수초 허용)
     * @param graceSeconds 추가 대기 시간(초). null이면 추가 유예는 없지만 현재 미완성 분은 대기한다.
     * @return 확인 대상 끝은 내림, 미래 시작은 올림한 분 경계다. 정확한 분 경계는 그대로다.
     */
    fun boundaries(
        asOf: Instant,
        graceSeconds: Long?,
    ): NaraCoverageTimeBoundaries {
        val minute = asOf.truncatedTo(ChronoUnit.MINUTES)
        return NaraCoverageTimeBoundaries(
            asOf.minusSeconds(graceSeconds ?: 0).truncatedTo(ChronoUnit.MINUTES),
            if (asOf.equals(minute)) minute else minute.plusSeconds(60),
        )
    }
}
