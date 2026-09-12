package kr.co.mate.mate_api.domain.bid.collectioncoverage

import java.time.Instant

/** 한 그룹의 실제 관리·확인 대상·충족·부족·대기·미래 구간이다. */
data class NaraCoverageWindowAssessment(
    val managed: List<NaraCoverageInterval>,
    val eligible: List<NaraCoverageInterval>,
    val covered: List<NaraCoverageInterval>,
    val missing: List<NaraCoverageInterval>,
    val grace: List<NaraCoverageInterval>,
    val future: List<NaraCoverageInterval>,
)

/** 같은 시간의 중복 실행은 충족 시간을 늘리지 않는다. 관리 범위 밖의 근거도 확인 대상을 임의로 넓히지 않는다. */
object NaraCoverageWindowPolicy {
    /**
     * M=관리 합집합, E=유예 절삭, C=E와 검증 합집합의 교집합, missing=E−C를 계산한다.
     * @param window 표시할 실제 반개구간
     * @param accepted 해당 그룹에 정상 접수된 관리 범위. 없으면 빈 목록이다.
     * @param operationalStart 운영 관리 시작. null이면 운영 범위를 추가하지 않는다.
     * @param boundaries 서버 시각과 유예에서 얻은 분 단위 경계
     * @param proof 시간이 유효한 확정 그룹 인증 범위. 없는 증거는 추정하지 않는다.
     * @return 모든 구간을 window로 자른 결과. 빈 eligible은 확인 대상 없음이지 인증 성공이 아니다.
     */
    fun assess(
        window: NaraCoverageInterval,
        accepted: List<NaraCoverageInterval>,
        operationalStart: Instant?,
        boundaries: NaraCoverageTimeBoundaries,
        proof: List<NaraCoverageInterval>,
    ): NaraCoverageWindowAssessment {
        // 정상 접수 범위와 운영 시작 범위를 합쳐 표시 창 안의 관리 대상만 남긴다.
        val operational =
            operationalStart?.takeIf { it < window.endExclusive }?.let {
                NaraCoverageInterval(maxOf(it, window.start), window.endExclusive)
            }
        val managed =
            NaraCoverageIntervals.union(
                accepted.mapNotNull { NaraCoverageIntervals.intersect(it, window) } + listOfNotNull(operational),
            )
        // 아직 확인하면 안 되는 유예와 미래를 분리해 실제 확인 대상 경계를 만든다.
        val eligible =
            managed.mapNotNull {
                if (it.start <
                    boundaries.eligibleCutoff
                ) {
                    NaraCoverageInterval(it.start, minOf(it.endExclusive, boundaries.eligibleCutoff))
                } else {
                    null
                }
            }
        val future =
            managed.mapNotNull {
                if (it.endExclusive >
                    boundaries.futureStart
                ) {
                    NaraCoverageInterval(maxOf(it.start, boundaries.futureStart), it.endExclusive)
                } else {
                    null
                }
            }
        // 중복 근거는 시간을 늘리지 않으며 확인 대상에서 충족된 범위만 뺀다.
        val covered = NaraCoverageIntervals.intersection(eligible, proof)
        return NaraCoverageWindowAssessment(
            managed,
            eligible,
            covered,
            NaraCoverageIntervals.subtract(eligible, covered),
            NaraCoverageIntervals.subtract(managed, eligible + future),
            future,
        )
    }
}
