package kr.co.mate.mate_api.domain.bid.collectioncoverage

import java.time.Duration
import java.time.Instant

/** 시작을 포함하고 끝을 제외하는 실제 조회 범위다. 빈 범위는 목록의 빈 값으로 표현한다. */
data class NaraCoverageInterval(
    val start: Instant,
    val endExclusive: Instant,
) {
    init {
        require(start < endExclusive)
    }

    val durationSeconds: Long get() = Duration.between(start, endExclusive).seconds
}

/** 근거 부족은 원천 공고 유실이 아니라 확인 대상 시간에 대한 검증 증명이 없다는 뜻이다. */
enum class NaraCoverageQueryStatus { NOT_APPLICABLE, MISSING, PARTIAL, VERIFIED, UNKNOWN }

/** 관리 범위의 칸 점유 정도이며 검증 성공 여부와 독립적이다. */
enum class NaraCoverageScopeStatus { OUTSIDE_SCOPE, PARTIAL, FULL }

/** 시간 구간의 합집합·차집합과 근거 충족 여부를 판단하는 순수 정책이다. */
object NaraCoverageIntervals {
    /**
     * 선택 그룹의 관리 시간 합계로 칸의 관리 범위 상태를 결정한다. 인증 결과와 섞지 않는다.
     * @param managedSeconds 그룹별 중복 제거된 관리 시간 합계(초)
     * @param selectedSeconds 칸 길이에 선택 그룹 수를 곱한 전체 시간(초)
     * @return 관리가 없으면 OUTSIDE_SCOPE, 일부 그룹·시간만 관리하면 PARTIAL, 전부면 FULL이다.
     */
    fun scopeStatus(
        managedSeconds: Long,
        selectedSeconds: Long,
    ): NaraCoverageScopeStatus =
        when (managedSeconds) {
            0L -> NaraCoverageScopeStatus.OUTSIDE_SCOPE
            selectedSeconds -> NaraCoverageScopeStatus.FULL
            else -> NaraCoverageScopeStatus.PARTIAL
        }

    /**
     * 겹치거나 맞닿은 범위를 합쳐 중복 시간을 제거한다.
     * @param intervals 합칠 반개구간이며 빈 목록도 허용한다.
     * @return 시작 순서의 서로 겹치지 않는 구간. 입력이 비면 빈 목록이다.
     */
    fun union(intervals: List<NaraCoverageInterval>): List<NaraCoverageInterval> {
        val result = mutableListOf<NaraCoverageInterval>()
        for (next in intervals.sortedBy { it.start }) {
            val last = result.lastOrNull()
            if (last != null && next.start <= last.endExclusive) {
                result[result.lastIndex] = NaraCoverageInterval(last.start, maxOf(last.endExclusive, next.endExclusive))
            } else {
                result.add(next)
            }
        }
        return result
    }

    /**
     * 두 실제 범위의 공통 부분만 남긴다.
     * @param left 첫 번째 범위
     * @param right 자를 경계 범위
     * @return 교집합. 끝점만 맞닿거나 겹치지 않으면 null이다.
     */
    fun intersect(
        left: NaraCoverageInterval,
        right: NaraCoverageInterval,
    ): NaraCoverageInterval? {
        val start = maxOf(left.start, right.start)
        val end = minOf(left.endExclusive, right.endExclusive)
        return if (start < end) NaraCoverageInterval(start, end) else null
    }

    /**
     * 대상에서 이미 충족한 범위를 빼 실제 부족 구간을 계산한다.
     * @param base 확인 대상 구간. 중복은 합쳐진다.
     * @param removed 제외할 충족 구간. 중복은 합쳐진다.
     * @return 시작 순서의 남은 구간. 모두 충족했거나 대상이 없으면 빈 목록이다.
     */
    fun subtract(
        base: List<NaraCoverageInterval>,
        removed: List<NaraCoverageInterval>,
    ): List<NaraCoverageInterval> {
        val exclusions = union(removed)
        var firstExclusion = 0
        return union(base).flatMap { interval ->
            var cursor = interval.start
            val result = mutableListOf<NaraCoverageInterval>()
            while (firstExclusion < exclusions.size && exclusions[firstExclusion].endExclusive <= cursor) firstExclusion++
            for (index in firstExclusion until exclusions.size) {
                val cut = exclusions[index]
                if (cut.endExclusive <= cursor) continue
                if (cut.start >= interval.endExclusive) break
                if (cut.start > cursor) result.add(NaraCoverageInterval(cursor, cut.start))
                cursor = maxOf(cursor, cut.endExclusive)
                if (cursor >= interval.endExclusive) break
            }
            if (cursor < interval.endExclusive) result.add(NaraCoverageInterval(cursor, interval.endExclusive))
            result
        }
    }

    /**
     * 두 구간 집합을 합친 뒤 정렬된 경계를 한 번씩 지나 교집합을 구한다.
     * @param left 첫 번째 집합. 중복과 빈 목록을 허용한다.
     * @param right 두 번째 집합. 중복과 빈 목록을 허용한다.
     * @return 중복되지 않는 공통 구간. 공통 시간이 없으면 빈 목록이다.
     */
    fun intersection(
        left: List<NaraCoverageInterval>,
        right: List<NaraCoverageInterval>,
    ): List<NaraCoverageInterval> {
        val a = union(left)
        val b = union(right)
        val result = mutableListOf<NaraCoverageInterval>()
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) {
            intersect(a[i], b[j])?.let(result::add)
            if (a[i].endExclusive <= b[j].endExclusive) i++ else j++
        }
        return result
    }

    /**
     * 확인 대상과 충족 시간의 합계로 서버 대표 상태를 결정한다. 관리·미래·진행 상태는 섞지 않는다.
     * @param eligibleSeconds 그룹별 확인 대상 시간의 합계(초)
     * @param coveredSeconds 그룹별 중복 제거된 충족 시간의 합계(초)
     * @return 대상이 없으면 NOT_APPLICABLE, 일부만 충족하면 PARTIAL이다.
     */
    fun status(
        eligibleSeconds: Long,
        coveredSeconds: Long,
    ): NaraCoverageQueryStatus =
        when {
            eligibleSeconds == 0L -> NaraCoverageQueryStatus.NOT_APPLICABLE
            coveredSeconds == 0L -> NaraCoverageQueryStatus.MISSING
            coveredSeconds < eligibleSeconds -> NaraCoverageQueryStatus.PARTIAL
            else -> NaraCoverageQueryStatus.VERIFIED
        }
}
