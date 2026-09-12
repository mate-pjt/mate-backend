package kr.co.mate.mate_api.domain.bid.entity.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageIntervals
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFailureDecision
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFailurePolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFailureSegment
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFailureStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyEvent
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyEventType
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyRejection
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.random.Random

class NaraRangeFailurePolicyTest {
    private val start = Instant.parse("2026-09-09T00:00:00Z")
    private val confirmed = start.plusSeconds(31 * 86400)
    private val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)

    private fun span(
        from: Int,
        to: Int,
    ) = NaraCoverageInterval(start.plusSeconds(from * 60L), start.plusSeconds(to * 60L))

    private fun event(
        sequence: Long,
        from: Int,
        to: Int,
        type: NaraRangePolicyEventType = NaraRangePolicyEventType.FAILED,
    ) = NaraRangePolicyEvent(
        "event-$sequence",
        sequence,
        group,
        span(from, to),
        type,
        confirmed,
        if (type == NaraRangePolicyEventType.ADMIN_RESUMED) null else sequence,
        if (type == NaraRangePolicyEventType.VERIFIED_SUCCESS) "proof-$sequence" else null,
    )

    private fun evaluate(
        events: List<NaraRangePolicyEvent>,
        window: NaraCoverageInterval = span(0, 90),
        now: Instant = confirmed,
    ) = NaraRangeFailurePolicy.evaluate(group, window, events, now)

    private fun segments(
        events: List<NaraRangePolicyEvent>,
        window: NaraCoverageInterval = span(0, 90),
        now: Instant = confirmed,
    ) = (evaluate(events, window, now) as NaraRangeFailureDecision.Evaluated).segments

    @Test fun `partial overlap produces three four one failures without widening adjacent windows`() {
        val events = (1L..3).map { event(it, 0, 60) } + event(4, 30, 90)
        val result = segments(events)
        assertThat(result.map { it.interval }).containsExactly(span(0, 30), span(30, 60), span(60, 90))
        assertThat(result.map { it.failureCount }).containsExactly(3, 4, 1)
        assertThat(
            result.map {
                it.status
            },
        ).containsExactly(NaraRangeFailureStatus.BACKOFF, NaraRangeFailureStatus.NEEDS_REVIEW, NaraRangeFailureStatus.BACKOFF)
        assertThat(result.map { it.nextEligibleAt }).containsExactly(confirmed.plusSeconds(7200), null, confirmed.plusSeconds(600))
    }

    @Test fun `new request or force or range splitting cannot reset failures`() {
        val events = (1L..4).map { event(it, 0, 60) }
        assertThat(segments(events, span(15, 20), confirmed.plusSeconds(86400)).single().failureCount).isEqualTo(4)
        assertThat(
            segments(events, span(15, 20), confirmed.plusSeconds(86400)).single().status,
        ).isEqualTo(NaraRangeFailureStatus.NEEDS_REVIEW)
    }

    @Test fun `success resets only certified group and actual interval`() {
        val events = (1L..4).map { event(it, 0, 90) } + event(5, 30, 60, NaraRangePolicyEventType.VERIFIED_SUCCESS)
        val result = segments(events)
        assertThat(result.map { it.failureCount }).containsExactly(4, 0, 4)
        assertThat(result[1].lastFailureAt).isNull()
        assertThat(result[1].resetSequence).isEqualTo(5)
        val other = group.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT)
        assertThat(
            segments(
                events.map {
                    if (it.type ==
                        NaraRangePolicyEventType.VERIFIED_SUCCESS
                    ) {
                        it.copy(group = other)
                    } else {
                        it
                    }
                },
            ).single().failureCount,
        ).isEqualTo(4)
    }

    @Test fun `multiple admin resumes with null attempt ids remain independent and preserve later failures`() {
        val result =
            segments(
                listOf(
                    event(1, 0, 90),
                    event(2, 0, 30, NaraRangePolicyEventType.ADMIN_RESUMED),
                    event(3, 60, 90, NaraRangePolicyEventType.ADMIN_RESUMED),
                    event(4, 0, 15),
                ),
            )
        assertThat(result.map { it.failureCount }).containsExactly(1, 0, 1, 0)
        assertThat(result.map { it.resetSequence }).containsExactly(2, 2, 0, 3)
    }

    @Test fun `five minute failure does not block unattempted next twenty five minutes`() {
        val result = segments((1L..4).map { event(it, 0, 5) }, span(0, 30))
        assertThat(result.map { it.interval }).containsExactly(span(0, 5), span(5, 30))
        assertThat(result.map { it.failureCount }).containsExactly(4, 0)
        assertThat(result.last().status).isEqualTo(NaraRangeFailureStatus.AVAILABLE)
    }

    @Test fun `backoff allows at exact boundary and second failure uses thirty minutes`() {
        val events = listOf(event(1, 0, 30), event(2, 0, 30).copy(confirmedAt = confirmed.plusSeconds(60)))
        assertThat(segments(events, span(0, 30), confirmed.plusSeconds(1859)).single().status).isEqualTo(NaraRangeFailureStatus.BACKOFF)
        assertThat(segments(events, span(0, 30), confirmed.plusSeconds(1860)).single().status).isEqualTo(NaraRangeFailureStatus.AVAILABLE)
        assertThat(segments(events, span(0, 30)).single().lastFailureAt).isEqualTo(confirmed.plusSeconds(60))
    }

    @Test fun `policy sequence not event id timestamp or arrival order owns reset ordering`() {
        val first = event(1, 0, 30).copy(eventId = "zzz", confirmedAt = confirmed.plusSeconds(30))
        val reset = event(2, 0, 30, NaraRangePolicyEventType.ADMIN_RESUMED).copy(eventId = "aaa")
        val later = event(3, 0, 30).copy(eventId = "bbb", confirmedAt = confirmed.minusSeconds(30))
        val expected = segments(listOf(first, reset, later), span(0, 30))
        assertThat(expected.single().failureCount).isEqualTo(1)
        assertThat(expected.single().lastFailureAt).isEqualTo(later.confirmedAt)
        assertThat(segments(listOf(later, first, reset, first), span(0, 30))).isEqualTo(expected)
    }

    @Test fun `same event duplicate is idempotent but changed immutable fields conflict in both orders`() {
        val first = event(1, 0, 30)
        assertThat(segments(listOf(first, first), span(0, 30)).single().failureCount).isEqualTo(1)
        val conflicts =
            listOf(
                first.copy(window = span(0, 60)),
                first.copy(confirmedAt = confirmed.plusSeconds(1)),
                first.copy(policySequence = 2),
                first.copy(type = NaraRangePolicyEventType.ADMIN_RESUMED, attemptId = null),
            )
        for (conflict in conflicts) {
            assertThat(
                evaluate(listOf(first, conflict)),
            ).isEqualTo(NaraRangeFailureDecision.Rejected(NaraRangePolicyRejection.EVENT_CONFLICT))
            assertThat(
                evaluate(listOf(conflict, first)),
            ).isEqualTo(NaraRangeFailureDecision.Rejected(NaraRangePolicyRejection.EVENT_CONFLICT))
        }
    }

    @Test fun `same group policy sequence or attempt terminal cannot be reused as different event`() {
        val first = event(1, 0, 30)
        assertThat(evaluate(listOf(first, event(2, 0, 30).copy(policySequence = 1))))
            .isEqualTo(NaraRangeFailureDecision.Rejected(NaraRangePolicyRejection.EVENT_CONFLICT))
        assertThat(evaluate(listOf(first, event(2, 0, 30, NaraRangePolicyEventType.VERIFIED_SUCCESS).copy(attemptId = 1))))
            .isEqualTo(NaraRangeFailureDecision.Rejected(NaraRangePolicyRejection.EVENT_CONFLICT))
    }

    @Test fun `invalid facts and future prefetch success cannot reset policy`() {
        val invalid =
            listOf(
                event(1, 0, 30).copy(policySequence = 0),
                event(1, 0, 30).copy(attemptId = null),
                event(1, 0, 30, NaraRangePolicyEventType.VERIFIED_SUCCESS).copy(verificationId = null),
                event(1, 0, 30, NaraRangePolicyEventType.VERIFIED_SUCCESS).copy(confirmedAt = start),
                event(1, 0, 30).copy(window = NaraCoverageInterval(start.plusSeconds(1), start.plusSeconds(60))),
            )
        invalid.forEach {
            assertThat(
                evaluate(listOf(it)),
            ).isEqualTo(NaraRangeFailureDecision.Rejected(NaraRangePolicyRejection.INVALID_INPUT))
        }
    }

    @Test fun `ten thousand distinct intervals stay within exact output cap and plus one input fails`() {
        val events = (1L..10000).map { event(it, (it * 2 - 1).toInt(), (it * 2).toInt()) }
        val result = segments(events, span(0, 20001))
        assertThat(result).hasSize(20001)
        assertThat(result.sumOf { it.interval.durationSeconds }).isEqualTo(20001L * 60)
        assertThat(evaluate(events + event(10001, 0, 1), span(0, 20001)))
            .isEqualTo(NaraRangeFailureDecision.Rejected(NaraRangePolicyRejection.LIMIT_EXCEEDED))
    }

    @Test fun `small deterministic random fixtures match simple independent quadratic oracle`() {
        val random = Random(225)
        repeat(200) { fixture ->
            val events =
                (1L..random.nextInt(1, 40).toLong()).map { sequence ->
                    val from = random.nextInt(0, 89)
                    val to = random.nextInt(from + 1, 91)
                    val type = NaraRangePolicyEventType.entries[random.nextInt(3)]
                    event(
                        sequence,
                        from,
                        to,
                        type,
                    ).copy(confirmedAt = confirmed.plusSeconds(random.nextLong(-100, 100)), eventId = "$fixture-$sequence")
                }
            val shuffled = events.shuffled(random) + events.take(2)
            assertThat(
                segments(shuffled, span(0, 90), confirmed.plusSeconds(700)),
            ).isEqualTo(oracle(events, span(0, 90), confirmed.plusSeconds(700)))
        }
    }

    private fun oracle(
        events: List<NaraRangePolicyEvent>,
        window: NaraCoverageInterval,
        asOf: Instant,
    ): List<NaraRangeFailureSegment> {
        val boundaries =
            (
                listOf(window.start, window.endExclusive) +
                    events.flatMap {
                        NaraCoverageIntervals.intersect(window, it.window)?.let { span -> listOf(span.start, span.endExclusive) }.orEmpty()
                    }
            ).distinct().sorted()
        return boundaries.zipWithNext().map { (from, to) ->
            val active = events.filter { it.window.start <= from && it.window.endExclusive >= to }
            val reset = active.filter { it.type != NaraRangePolicyEventType.FAILED }.maxOfOrNull { it.policySequence } ?: 0L
            val failures = active.filter { it.type == NaraRangePolicyEventType.FAILED && it.policySequence > reset }
            val latest = failures.maxByOrNull { it.policySequence }?.confirmedAt
            val delay =
                when (failures.size) {
                    1 -> 600L
                    2 -> 1800L
                    3 -> 7200L
                    else -> null
                }
            val next = delay?.let { latest!!.plusSeconds(it) }
            val status =
                when {
                    failures.size >= 4 -> NaraRangeFailureStatus.NEEDS_REVIEW
                    next != null && asOf < next -> NaraRangeFailureStatus.BACKOFF
                    else -> NaraRangeFailureStatus.AVAILABLE
                }
            NaraRangeFailureSegment(NaraCoverageInterval(from, to), failures.size, latest, next, status, reset)
        }
    }
}
