package kr.co.mate.mate_api.domain.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageIntervals
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeSet

/** 실제 인증·예약·연속 실패의 경계를 한 번씩 순회하여 선택을 겹치지 않는 접수 구간으로 나눈다. */
object NaraRangeRequestPlanner {
    const val MAX_ROWS = 10_000
    const val MAX_INTERVALS = 10_000
    const val MAX_TARGETS = 1_000
    private val zone = ZoneId.of("Asia/Seoul")
    private val minimum = LocalDate.of(2000, 1, 1).atStartOfDay(zone).toInstant()
    private val maximum = LocalDate.of(9999, 1, 1).atStartOfDay(zone).toInstant()

    /**
     * 원천에 다시 질의할 수 있는 안전한 과거 선택인지 확인한다.
     * @param selection 명시된 그룹과 UTC 시작/배타 종료다. 극단 Instant도 예외 없이 거절한다.
     * @param pageSize 원천 요청 페이지 크기(1~1,000)다.
     * @param asOf 현재 잠금 경계에서 취득한 서버 판단 시각이다.
     * @return 서울 연도 2000~9998, 분 경계, 최대 31일의 과거 범위이면 true다.
     */
    fun validSelection(
        selection: NaraRangeSelection,
        pageSize: Int,
        asOf: Instant,
    ): Boolean =
        selection.windowStart >= minimum &&
            selection.windowEndExclusive < maximum &&
            selection.windowStart < selection.windowEndExclusive &&
            selection.windowEndExclusive <= asOf &&
            minuteAligned(selection.windowStart) &&
            minuteAligned(selection.windowEndExclusive) &&
            Duration.between(selection.windowStart, selection.windowEndExclusive) <= Duration.ofDays(31) &&
            pageSize in 1..1000 &&
            selection.expectedGroups.size in 1..6 &&
            selection.expectedGroups.all { it.queryType in setOf(NaraBidNoticeQueryType.REGISTERED_AT, NaraBidNoticeQueryType.CHANGED_AT) }

    /**
     * 원선택을 인증 제외·예약 경합·실패 대기·실행 가능 구간으로 완전히 분류한다.
     * @param selection 유효성을 함께 확인할 명시적 원선택이다.
     * @param mode 인증 구간을 제외할지 다시 실행할지의 선택이다.
     * @param pageSize 고정할 원천 페이지 크기다.
     * @param snapshot 선택과 겹친 bounded 저장 근거다. 오래된 성공을 새 실패로 삭제하지 않는다.
     * @param asOf 이번 계획 판단의 서버 시각이며 fingerprint에 시각 자체를 넣지는 않는다.
     * @return 전체 판정 계획 또는 전체 거절이다. 실행 0개와 NO_ACTION은 다른 의미다.
     */
    fun plan(
        selection: NaraRangeSelection,
        mode: NaraRangeRequestMode,
        pageSize: Int,
        snapshot: NaraRangePlanningSnapshot,
        asOf: Instant,
    ): NaraRangePlanningDecision {
        if (!validSelection(selection, pageSize, asOf) || !selection.collectionProfile.permits(mode)) {
            return rejected(NaraRangePlanningRejection.INVALID_INPUT)
        }
        if (snapshot.evidence.size > MAX_ROWS || snapshot.events.size > MAX_ROWS || snapshot.reservations.size > MAX_ROWS) {
            return rejected(NaraRangePlanningRejection.LIMIT_EXCEEDED)
        }
        return try {
            buildPlan(selection, mode, pageSize, snapshot, asOf)
        } catch (_: PlanLimitExceeded) {
            rejected(NaraRangePlanningRejection.LIMIT_EXCEEDED)
        }
    }

    /**
     * 동일 요청 키의 업무 본문을 비교하는 hash를 만든다. 일회성 preview 정보와 actor는 입력하지 않는다.
     * @param selection 정규화된 그룹 선택이다.
     * @param mode 실제 접수 모드다.
     * @param pageSize 접수할 고정 페이지 크기다.
     * @param reason 공백을 정리한 접수 사유다.
     * @param forceConfirmed FORCE 확인의 실제 값이다.
     * @return 길이 프레이밍한 UTF-8 값들의 SHA-256 hex다. 인증 수단이 아니다.
     */
    fun bodyFingerprint(
        selection: NaraRangeSelection,
        mode: NaraRangeRequestMode,
        pageSize: Int,
        reason: String,
        forceConfirmed: Boolean,
    ): String = digest(selectionFields(selection) + sequenceOf(mode.name, pageSize.toString(), reason, forceConfirmed.toString()))

    /** 실패 정책의 판단까지 끝낸 뒤 결과만 모아, 큰 JSON이나 원문을 잠금 안에서 재해석하지 않는다. */
    private fun buildPlan(
        selection: NaraRangeSelection,
        mode: NaraRangeRequestMode,
        pageSize: Int,
        snapshot: NaraRangePlanningSnapshot,
        asOf: Instant,
    ): NaraRangePlanningDecision {
        val window = NaraCoverageInterval(selection.windowStart, selection.windowEndExclusive)
        val intervals = mutableListOf<NaraRangePlannedInterval>()
        val evidence = snapshot.evidence.filter { it.verifiedAt >= it.window.endExclusive && it.verifiedAt <= asOf }
        // 원선택은 영속 복원용이며 실행 판정 구간과 별개로 보존한다.
        orderedGroups(
            selection.expectedGroups,
        ).forEach { append(intervals, NaraRangePlannedInterval(it, window, NaraRangeIntervalKind.SELECTED)) }
        for (group in orderedGroups(selection.expectedGroups)) {
            val failure = NaraRangeFailurePolicy.evaluate(group, window, snapshot.events, asOf)
            if (failure is NaraRangeFailureDecision.Rejected) {
                return rejected(
                    if (failure.reason ==
                        NaraRangePolicyRejection.LIMIT_EXCEEDED
                    ) {
                        NaraRangePlanningRejection.LIMIT_EXCEEDED
                    } else {
                        NaraRangePlanningRejection.INVALID_HISTORY
                    },
                )
            }
            val reservations =
                snapshot.reservations
                    .filter { it.group == group && it.status != NaraRangeReservationStatus.RELEASED }
                    .sortedWith(compareBy({ it.targetId }, { it.window.start }, { it.window.endExclusive }, { it.status.name }))
            classify(
                group,
                window,
                mode,
                evidence.filter { it.group == group },
                reservations,
                (failure as NaraRangeFailureDecision.Evaluated).segments,
                intervals,
            )
        }
        // 일 경계로만 실제 실행을 나누고, 같은 window를 가진 그룹을 하나의 target으로 합친다.
        val targets = targets(intervals.filter { it.kind == NaraRangeIntervalKind.ACCEPTED })
        val summary = summary(intervals, targets.size)
        val noAction =
            mode == NaraRangeRequestMode.MISSING_ONLY &&
                intervals
                    .filter { it.kind != NaraRangeIntervalKind.SELECTED }
                    .all { it.kind == NaraRangeIntervalKind.EXCLUDED && it.reason == NaraRangeIntervalReason.ALREADY_VERIFIED }
        val fingerprint = stateFingerprint(selection, mode, pageSize, intervals, snapshot)
        return NaraRangePlanningDecision.Planned(
            NaraRangeRequestPlan(selection, mode, pageSize, intervals, targets, summary, fingerprint, noAction),
        )
    }

    /** 각 경계의 활성 근거·예약·실패 상태만 갱신한다. 매 조각마다 전체 이력을 다시 검색하지 않는다. */
    private fun classify(
        group: NaraCollectionCoverageGroup,
        window: NaraCoverageInterval,
        mode: NaraRangeRequestMode,
        evidence: List<NaraRangePlanningEvidence>,
        reservations: List<NaraRangePlanningReservation>,
        failures: List<NaraRangeFailureSegment>,
        result: MutableList<NaraRangePlannedInterval>,
    ) {
        val boundaries = sortedMapOf<Instant, MutableList<BoundaryChange>>()
        boundaries[window.start] = mutableListOf()
        boundaries[window.endExclusive] = mutableListOf()

        fun add(
            kind: Int,
            index: Int,
            candidate: NaraCoverageInterval,
        ) {
            val clipped = NaraCoverageIntervals.intersect(window, candidate) ?: return
            boundaries.getOrPut(clipped.start) { mutableListOf() }.add(BoundaryChange(kind, index, true))
            boundaries.getOrPut(clipped.endExclusive) { mutableListOf() }.add(BoundaryChange(kind, index, false))
        }
        evidence.forEachIndexed { index, value -> add(0, index, value.window) }
        reservations.forEachIndexed { index, value -> add(1, index, value.window) }
        failures.forEachIndexed { index, value -> add(2, index, value.interval) }
        val active = Array(3) { TreeSet<Int>() }
        var previous: Instant? = null
        for ((at, changes) in boundaries) {
            val from = previous
            if (from != null && from < at) {
                val segment = NaraCoverageInterval(from, at)
                val failure = active[2].firstOrNull()?.let(failures::get)
                val reservation = active[1].firstOrNull()?.let(reservations::get)
                val interval =
                    when {
                        mode == NaraRangeRequestMode.MISSING_ONLY && active[0].isNotEmpty() ->
                            NaraRangePlannedInterval(
                                group,
                                segment,
                                NaraRangeIntervalKind.EXCLUDED,
                                NaraRangeIntervalReason.ALREADY_VERIFIED,
                            )
                        reservation != null ->
                            NaraRangePlannedInterval(
                                group,
                                segment,
                                NaraRangeIntervalKind.CONFLICTING,
                                if (reservation.status ==
                                    NaraRangeReservationStatus.NEEDS_REVIEW
                                ) {
                                    NaraRangeIntervalReason.NEEDS_REVIEW
                                } else {
                                    NaraRangeIntervalReason.RESERVED
                                },
                                conflictingTargetId = reservation.targetId,
                                reservationStatus = reservation.status,
                            )
                        failure?.status == NaraRangeFailureStatus.NEEDS_REVIEW || failure?.status == NaraRangeFailureStatus.BACKOFF ->
                            NaraRangePlannedInterval(
                                group,
                                segment,
                                NaraRangeIntervalKind.EXCLUDED,
                                if (failure.status ==
                                    NaraRangeFailureStatus.NEEDS_REVIEW
                                ) {
                                    NaraRangeIntervalReason.NEEDS_REVIEW
                                } else {
                                    NaraRangeIntervalReason.BACKOFF
                                },
                                failure.failureCount,
                                failure.nextEligibleAt,
                            )
                        else -> NaraRangePlannedInterval(group, segment, NaraRangeIntervalKind.ACCEPTED)
                    }
                append(result, interval)
            }
            changes.forEach { if (it.added) active[it.kind].add(it.index) else active[it.kind].remove(it.index) }
            previous = at
        }
    }

    /** 동일 사유의 맞닿은 구간만 합치고 새 행을 추가하기 전에 전체 응답 상한을 확인한다. */
    private fun append(
        result: MutableList<NaraRangePlannedInterval>,
        next: NaraRangePlannedInterval,
    ) {
        val previous = result.lastOrNull()
        if (previous != null && previous.window.endExclusive == next.window.start && previous.copy(window = next.window) == next) {
            result[result.lastIndex] = previous.copy(window = NaraCoverageInterval(previous.window.start, next.window.endExclusive))
        } else {
            if (result.size >= MAX_INTERVALS) throw PlanLimitExceeded()
            result.add(next)
        }
    }

    /** 합친 실행 구간을 서울 자정으로 분할하며 대상 수 초과는 일부 대상 반환 없이 거절한다. */
    private fun targets(intervals: List<NaraRangePlannedInterval>): List<NaraRangePlannedTarget> {
        val grouped = linkedMapOf<NaraCoverageInterval, MutableSet<NaraCollectionCoverageGroup>>()
        for (interval in intervals) {
            var cursor = interval.window.start
            while (cursor < interval.window.endExclusive) {
                val nextDay =
                    cursor
                        .atZone(zone)
                        .toLocalDate()
                        .plusDays(1)
                        .atStartOfDay(zone)
                        .toInstant()
                val end = minOf(nextDay, interval.window.endExclusive)
                val window = NaraCoverageInterval(cursor, end)
                if (window !in grouped && grouped.size >= MAX_TARGETS) throw PlanLimitExceeded()
                grouped.getOrPut(window) { linkedSetOf() }.add(interval.group)
                cursor = end
            }
        }
        return grouped.entries
            .sortedWith(
                compareBy({ it.key.start }, { it.key.endExclusive }),
            ).map { NaraRangePlannedTarget(it.key, it.value) }
    }

    /** 겹치지 않는 각 분류의 그룹 시간을 따로 합산한다. 일부 제외가 있으면 선택 전체 예약으로 표시하지 않는다. */
    private fun summary(
        intervals: List<NaraRangePlannedInterval>,
        targets: Int,
    ): NaraRangePlanSummary {
        fun seconds(kind: NaraRangeIntervalKind) = intervals.filter { it.kind == kind }.sumOf { it.window.durationSeconds }

        fun count(kind: NaraRangeIntervalKind) = intervals.count { it.kind == kind }
        return NaraRangePlanSummary(
            seconds(NaraRangeIntervalKind.SELECTED),
            seconds(NaraRangeIntervalKind.ACCEPTED),
            seconds(NaraRangeIntervalKind.EXCLUDED),
            seconds(NaraRangeIntervalKind.CONFLICTING),
            count(NaraRangeIntervalKind.SELECTED),
            count(NaraRangeIntervalKind.ACCEPTED),
            count(NaraRangeIntervalKind.EXCLUDED),
            count(NaraRangeIntervalKind.CONFLICTING),
            targets,
            seconds(NaraRangeIntervalKind.SELECTED) == seconds(NaraRangeIntervalKind.ACCEPTED),
        )
    }

    /** 순서가 바뀐 같은 DB 자료는 같은 digest다. 현재 시각 대신 실제 판단 결과와 불변 자료를 포함한다. */
    private fun stateFingerprint(
        selection: NaraRangeSelection,
        mode: NaraRangeRequestMode,
        pageSize: Int,
        intervals: List<NaraRangePlannedInterval>,
        snapshot: NaraRangePlanningSnapshot,
    ): String =
        digest(
            sequence {
                yieldAll(selectionFields(selection))
                yield(mode.name)
                yield(pageSize.toString())
                snapshot.evidence.distinct().sortedBy { it.evidenceId }.forEach {
                    yield(it.evidenceId)
                    yield(it.group.sourceOperation.name)
                    yield(it.group.queryType.name)
                    yield(it.window.start.toString())
                    yield(it.window.endExclusive.toString())
                    yield(it.verifiedAt.toString())
                }
                snapshot.events
                    .distinct()
                    .sortedWith(
                        compareBy({
                            it.group.sourceOperation.name
                        }, { it.group.queryType.name }, { it.policySequence }),
                    ).forEach {
                        yield(it.eventId)
                        yield(it.group.sourceOperation.name)
                        yield(it.group.queryType.name)
                        yield(it.policySequence.toString())
                        yield(it.type.name)
                        yield(it.window.start.toString())
                        yield(it.window.endExclusive.toString())
                        yield(it.confirmedAt.toString())
                        yield(it.attemptId?.toString().orEmpty())
                        yield(it.verificationId.orEmpty())
                    }
                snapshot.reservations
                    .distinct()
                    .sortedWith(
                        compareBy(
                            { it.targetId },
                            { it.group.sourceOperation.name },
                            { it.group.queryType.name },
                            { it.window.start },
                            { it.window.endExclusive },
                            { it.status.name },
                        ),
                    ).forEach {
                        yield(it.targetId.toString())
                        yield(it.group.sourceOperation.name)
                        yield(it.group.queryType.name)
                        yield(it.status.name)
                        yield(it.window.start.toString())
                        yield(it.window.endExclusive.toString())
                    }
                intervals.forEach {
                    yield(it.group.sourceOperation.name)
                    yield(it.group.queryType.name)
                    yield(it.window.start.toString())
                    yield(it.window.endExclusive.toString())
                    yield(it.kind.name)
                    yield(it.reason?.name.orEmpty())
                    yield(it.failureCount?.toString().orEmpty())
                    yield(it.nextEligibleAt?.toString().orEmpty())
                    yield(it.conflictingTargetId?.toString().orEmpty())
                    yield(it.reservationStatus?.name.orEmpty())
                }
            },
        )

    /** 그룹의 입력 배열 순서와 무관한 고정 직렬화 순서를 사용한다. */
    private fun selectionFields(selection: NaraRangeSelection): Sequence<String> =
        sequence {
            // 목록 전용은 과거 요청의 digest를 그대로 보존한다. 상세 요청만 목적을 구분한다.
            if (selection.collectionProfile != NaraRangeCollectionProfile.LIST_ONLY) {
                yield("collectionProfile")
                yield(selection.collectionProfile.name)
            }
            yield(selection.windowStart.toString())
            yield(selection.windowEndExclusive.toString())
            orderedGroups(selection.expectedGroups).forEach {
                yield(it.sourceOperation.name)
                yield(it.queryType.name)
            }
        }

    /** 값 경계를 길이로 구분해 구분자가 포함된 사유도 서로 다른 입력으로 보존한다. */
    private fun digest(fields: Sequence<String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fields.forEach {
            val bytes = it.toByteArray(Charsets.UTF_8)
            digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
            digest.update(bytes)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** 같은 업무·조회 기준을 입력 순서와 무관한 순서로 처리하여 접수 구간과 hash를 안정적으로 만든다. */
    private fun orderedGroups(groups: Set<NaraCollectionCoverageGroup>) =
        groups.sortedWith(compareBy({ it.sourceOperation.name }, { it.queryType.name }))

    /** 소수초나 초 단위를 절삭해 원요청과 다른 범위를 만들지 않는다. */
    private fun minuteAligned(at: Instant) = at.nano == 0 && at.epochSecond % 60 == 0L

    private fun rejected(reason: NaraRangePlanningRejection) = NaraRangePlanningDecision.Rejected(reason)

    private data class BoundaryChange(
        val kind: Int,
        val index: Int,
        val added: Boolean,
    )

    private class PlanLimitExceeded : RuntimeException()
}
