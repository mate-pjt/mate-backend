package kr.co.mate.mate_api.domain.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageIntervals
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import java.time.Instant
import java.util.TreeSet

/**
 * 실제 구간 이력을 endpoint sweep으로 해석한다. 겹친 부분만 실패·reset 영향을 받고 인접 미시도 시간은 그대로다.
 * 최대 10,000개 입력을 정렬하고 각 경계에서 O(log N) 갱신/질의하므로 O(N log N), 메모리는 O(N)이다.
 * 30분 lattice로 확대하거나 원천 페이지를 시간별 성공으로 추정하지 않는다.
 */
object NaraRangeFailurePolicy {
    const val MAX_EVENTS = 10_000
    const val MAX_SEGMENTS = 20_001

    /**
     * 선택 범위의 연속 실패와 재시도 가능 시각을 계산한다.
     * @param group 선택한 업무·등록/변경 그룹
     * @param window 분 단위 실제 반개구간. 결과는 이 범위 전체를 덮는다.
     * @param events 서버가 확정한 이력. 같은 객체의 재전달만 중복 제거하고 상이한 같은 식별자는 거절한다.
     * @param asOf 서버의 이번 판단 시각. event 순서가 아니라 백오프 경과 판단에만 쓴다.
     * @return 0회는 AVAILABLE, 1/2/3회는 10분/30분/2시간 대기, 4회 이상은 NEEDS_REVIEW다.
     * 입력 상한·잘못된 facts·불변 이력 충돌이면 부분 결과 없이 Rejected다. DB 원자성을 보장하는 함수는 아니다.
     */
    fun evaluate(
        group: NaraCollectionCoverageGroup,
        window: NaraCoverageInterval,
        events: List<NaraRangePolicyEvent>,
        asOf: Instant,
    ): NaraRangeFailureDecision {
        if (events.size > MAX_EVENTS) return rejected(NaraRangePolicyRejection.LIMIT_EXCEEDED)
        if (!validGroup(group) || !minuteAligned(window)) return rejected(NaraRangePolicyRejection.INVALID_INPUT)
        // 수락 이력 자체의 멱등성과 순서를 확인한 뒤 선택 그룹·구간만 자른다.
        val canonical = canonicalEvents(events) ?: return rejected(NaraRangePolicyRejection.EVENT_CONFLICT)
        if (canonical.any { !validEvent(it) }) return rejected(NaraRangePolicyRejection.INVALID_INPUT)
        val selected =
            canonical
                .filter { it.group == group && NaraCoverageIntervals.intersect(it.window, window) != null }
                .sortedBy { it.policySequence }
        val boundaries = sortedMapOf<Instant, MutableList<Change>>()
        boundaries[window.start] = mutableListOf()
        boundaries[window.endExclusive] = mutableListOf()
        selected.forEachIndexed { index, event ->
            val clipped = NaraCoverageIntervals.intersect(event.window, window)!!
            boundaries.getOrPut(clipped.start) { mutableListOf() }.add(Change(index + 1, true))
            boundaries.getOrPut(clipped.endExclusive) { mutableListOf() }.add(Change(index + 1, false))
        }
        // 활성 실패의 prefix count와 마지막 reset 순서를 갱신해 각 구간에서 전체 이력을 다시 훑지 않는다.
        val failures = FailurePrefixCounts(selected.size)
        val activeFailures = TreeSet<Int>()
        val activeResets = TreeSet<Int>()
        val result = mutableListOf<NaraRangeFailureSegment>()
        var previous: Instant? = null
        for ((at, changes) in boundaries) {
            val start = previous
            if (start != null && start < at) {
                if (result.size >= MAX_SEGMENTS) return rejected(NaraRangePolicyRejection.LIMIT_EXCEEDED)
                val resetRank = if (activeResets.isEmpty()) 0 else activeResets.last()
                val count = failures.countAfter(resetRank)
                val lastFailure = if (count == 0) null else selected[activeFailures.last() - 1]
                val resetSequence = if (resetRank == 0) 0L else selected[resetRank - 1].policySequence
                result.add(segment(NaraCoverageInterval(start, at), count, lastFailure?.confirmedAt, resetSequence, asOf))
            }
            changes.forEach { change ->
                if (selected[change.rank - 1].type == NaraRangePolicyEventType.FAILED) {
                    failures.update(change.rank, if (change.added) 1 else -1)
                    if (change.added) activeFailures.add(change.rank) else activeFailures.remove(change.rank)
                } else {
                    if (change.added) activeResets.add(change.rank) else activeResets.remove(change.rank)
                }
            }
            previous = at
        }
        return NaraRangeFailureDecision.Evaluated(result)
    }

    /** 동일 event·같은 group 순서·같은 attempt terminal의 내용이 달라지면 배열 도착 순서와 무관하게 충돌이다. */
    private fun canonicalEvents(events: List<NaraRangePolicyEvent>): List<NaraRangePolicyEvent>? {
        val ids = mutableMapOf<String, NaraRangePolicyEvent>()
        val sequences = mutableMapOf<Pair<NaraCollectionCoverageGroup, Long>, NaraRangePolicyEvent>()
        val terminals = mutableMapOf<Pair<NaraCollectionCoverageGroup, Long>, NaraRangePolicyEvent>()
        for (event in events) {
            val previous = ids.putIfAbsent(event.eventId, event)
            if (previous != null && previous != event) return null
            val sequenceEvent = sequences.putIfAbsent(event.group to event.policySequence, event)
            if (sequenceEvent != null && sequenceEvent != event) return null
            // 재개는 attempt가 없으므로 null을 공통 terminal 키로 사용하지 않는다.
            event.attemptId?.let {
                val terminal = terminals.putIfAbsent(event.group to it, event)
                if (terminal != null && terminal != event) return null
            }
        }
        return ids.values.toList()
    }

    /** 서버 facts 형식과 인증의 시간 경계만 검산한다. 실제 인증 행과 잠금은 저장 경계의 책임이다. */
    private fun validEvent(event: NaraRangePolicyEvent): Boolean {
        if (event.eventId.isBlank() ||
            event.eventId.length > 200 ||
            event.policySequence <= 0 ||
            !validGroup(event.group) ||
            !minuteAligned(event.window) ||
            event.confirmedAt > Instant.MAX.minusSeconds(7200)
        ) {
            return false
        }
        return when (event.type) {
            NaraRangePolicyEventType.FAILED -> event.attemptId != null && event.attemptId > 0 && event.verificationId == null
            NaraRangePolicyEventType.VERIFIED_SUCCESS ->
                event.attemptId != null &&
                    event.attemptId > 0 &&
                    !event.verificationId.isNullOrBlank() &&
                    event.verificationId.length <= 200 &&
                    event.confirmedAt >= event.window.endExclusive
            NaraRangePolicyEventType.ADMIN_RESUMED -> event.attemptId == null && event.verificationId == null
        }
    }

    /** 재개·실제 검증 성공 이후의 연속 실패만 기준으로 4회에 멈춘다. 4회 이상을 시간이 지나 자동 해제하지 않는다. */
    private fun segment(
        window: NaraCoverageInterval,
        count: Int,
        lastFailure: Instant?,
        reset: Long,
        asOf: Instant,
    ): NaraRangeFailureSegment {
        val delay =
            when (count) {
                1 -> 600L
                2 -> 1800L
                3 -> 7200L
                else -> null
            }
        val next = delay?.let { lastFailure!!.plusSeconds(it) }
        val status =
            when {
                count >= 4 -> NaraRangeFailureStatus.NEEDS_REVIEW
                next != null && asOf < next -> NaraRangeFailureStatus.BACKOFF
                else -> NaraRangeFailureStatus.AVAILABLE
            }
        return NaraRangeFailureSegment(window, count, lastFailure, next, status, reset)
    }

    private fun rejected(reason: NaraRangePolicyRejection) = NaraRangeFailureDecision.Rejected(reason)

    /** 원천 목록이 지원하는 등록·변경 기준만 구간 실패 정책의 대상이다. */
    private fun validGroup(group: NaraCollectionCoverageGroup) =
        group.queryType in setOf(NaraBidNoticeQueryType.REGISTERED_AT, NaraBidNoticeQueryType.CHANGED_AT)

    /** 원천에 다시 질의할 수 없는 초·소수초 조각을 만들지 않는다. */
    private fun minuteAligned(window: NaraCoverageInterval) =
        window.start.nano == 0 &&
            window.start.epochSecond % 60 == 0L &&
            window.endExclusive.nano == 0 &&
            window.endExclusive.epochSecond % 60 == 0L

    private data class Change(
        val rank: Int,
        val added: Boolean,
    )

    /** 이 정책의 압축 sequence 순위에만 사용하는 Fenwick count다. 외부에 범용 자료구조로 노출하지 않는다. */
    private class FailurePrefixCounts(
        size: Int,
    ) {
        private val counts = IntArray(size + 1)
        private var total = 0

        /**
         * 해당 순위 실패의 활성 개수를 갱신한다.
         * @param rank 선택 이력의 1부터 시작하는 압축 순위
         * @param delta 구간 진입은 +1, 이탈은 -1이다.
         */
        fun update(
            rank: Int,
            delta: Int,
        ) {
            total += delta
            var index = rank
            while (index < counts.size) {
                counts[index] += delta
                index += index and -index
            }
        }

        /**
         * 마지막 reset 이후의 활성 실패만 O(log N)에 센다.
         * @param rank 마지막 활성 reset 순위. 0이면 아직 reset이 없다.
         * @return 현재 구간의 연속 실패 수. reset 이후 실패가 없으면 0이다.
         */
        fun countAfter(rank: Int): Int {
            var prefix = 0
            var index = rank
            while (index > 0) {
                prefix += counts[index]
                index -= index and -index
            }
            return total - prefix
        }
    }
}
