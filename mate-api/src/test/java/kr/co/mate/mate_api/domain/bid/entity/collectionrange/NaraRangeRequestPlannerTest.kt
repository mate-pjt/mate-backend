package kr.co.mate.mate_api.domain.bid.entity.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeIntervalKind
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeIntervalReason
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanningDecision
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanningEvidence
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanningRejection
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanningReservation
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanningSnapshot
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyEvent
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyEventType
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestPlanner
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeReservationStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class NaraRangeRequestPlannerTest {
    @Test
    fun `detail profile binds both fingerprints and requires explicit force`() {
        val original = selection()
        val details = original.copy(collectionProfile = NaraRangeCollectionProfile.LIST_WITH_DETAILS)
        val legacyHash = NaraRangeRequestPlanner.bodyFingerprint(original, NaraRangeRequestMode.FORCE, 100, "same", true)
        assertThat(
            NaraRangeRequestPlanner.bodyFingerprint(
                original.copy(collectionProfile = NaraRangeCollectionProfile.LIST_ONLY),
                NaraRangeRequestMode.FORCE,
                100,
                "same",
                true,
            ),
        ).isEqualTo(legacyHash)
        assertThat(NaraRangeRequestPlanner.bodyFingerprint(details, NaraRangeRequestMode.FORCE, 100, "same", true)).isNotEqualTo(legacyHash)
        assertThat(result(selection = details)).isEqualTo(NaraRangePlanningDecision.Rejected(NaraRangePlanningRejection.INVALID_INPUT))
        assertThat(plan(selection = details, mode = NaraRangeRequestMode.FORCE).stateFingerprint)
            .isNotEqualTo(plan(selection = original, mode = NaraRangeRequestMode.FORCE).stateFingerprint)
    }

    private val start = Instant.parse("2026-09-08T15:00:00Z")
    private val now = start.plusSeconds(86400L * 31)
    private val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
    private val changed = group.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT)
    private val empty = NaraRangePlanningSnapshot(emptyList(), emptyList(), emptyList())

    private fun span(
        from: Int,
        to: Int,
    ) = NaraCoverageInterval(start.plusSeconds(from * 60L), start.plusSeconds(to * 60L))

    private fun selection(
        from: Int = 0,
        to: Int = 90,
        groups: Set<NaraCollectionCoverageGroup> = setOf(group),
    ) = NaraRangeSelection(span(from, to).start, span(from, to).endExclusive, groups)

    private fun evidence(
        from: Int,
        to: Int,
        id: String = "proof",
    ) = NaraRangePlanningEvidence(id, group, span(from, to), now)

    private fun failure(
        id: Long,
        from: Int,
        to: Int,
    ) = NaraRangePolicyEvent("event-$id", id, group, span(from, to), NaraRangePolicyEventType.FAILED, now, id)

    private fun result(
        snapshot: NaraRangePlanningSnapshot = empty,
        selection: NaraRangeSelection = selection(),
        mode: NaraRangeRequestMode = NaraRangeRequestMode.MISSING_ONLY,
        at: Instant = now,
    ) = NaraRangeRequestPlanner.plan(selection, mode, 100, snapshot, at)

    private fun plan(
        snapshot: NaraRangePlanningSnapshot = empty,
        selection: NaraRangeSelection = selection(),
        mode: NaraRangeRequestMode = NaraRangeRequestMode.MISSING_ONLY,
        at: Instant = now,
    ) = (result(snapshot, selection, mode, at) as NaraRangePlanningDecision.Planned).plan

    @Test fun `overlapping proofs exclude their union but retain exact original selection`() {
        val result = plan(empty.copy(evidence = listOf(evidence(0, 30), evidence(20, 60, "second"))))
        assertThat(result.intervals.filter { it.kind == NaraRangeIntervalKind.EXCLUDED }.map { it.window }).containsExactly(span(0, 60))
        assertThat(result.targets.single().window).isEqualTo(span(60, 90))
        assertThat(result.summary.selectedGroupDurationSeconds).isEqualTo(5400)
        assertThat(result.summary.acceptedGroupDurationSeconds).isEqualTo(1800)
        assertThat(result.summary.selectionFullyScheduled).isFalse()
    }

    @Test fun `no action is only missing mode with every group actually certified`() {
        val certified = empty.copy(evidence = listOf(evidence(0, 90)))
        assertThat(plan(certified).noAction).isTrue()
        assertThat(plan(certified).targets).isEmpty()
        assertThat(plan(certified, mode = NaraRangeRequestMode.FORCE).targets).hasSize(1)
        assertThat(plan(certified, mode = NaraRangeRequestMode.FORCE).noAction).isFalse()
        assertThat(plan(certified, selection(groups = setOf(group, changed))).noAction).isFalse()
        assertThat(plan(certified, selection(groups = setOf(group, changed))).targets.single().expectedGroups).containsExactly(changed)
    }

    @Test fun `force still respects reservation and four failure review restriction`() {
        val snapshot =
            empty.copy(
                evidence = listOf(evidence(0, 90)),
                events = (1L..4).map { failure(it, 30, 90) },
                reservations = listOf(NaraRangePlanningReservation(9, group, span(0, 30), NaraRangeReservationStatus.HELD)),
            )
        val plan = plan(snapshot, mode = NaraRangeRequestMode.FORCE)
        assertThat(plan.targets).isEmpty()
        assertThat(plan.noAction).isFalse()
        assertThat(plan.summary.conflictingGroupDurationSeconds).isEqualTo(1800)
        assertThat(
            plan.intervals
                .filter {
                    it.kind == NaraRangeIntervalKind.EXCLUDED
                }.single()
                .reason,
        ).isEqualTo(NaraRangeIntervalReason.NEEDS_REVIEW)
    }

    @Test fun `backoff boundary changes executable plan without hashing current clock`() {
        val snapshot = empty.copy(events = listOf(failure(1, 0, 90)))
        val initial = plan(snapshot)
        assertThat(initial.targets).isEmpty()
        assertThat(plan(snapshot, at = now.plusSeconds(599)).stateFingerprint).isEqualTo(initial.stateFingerprint)
        val ready = plan(snapshot, at = now.plusSeconds(600))
        assertThat(ready.targets).hasSize(1)
        assertThat(ready.stateFingerprint).isNotEqualTo(initial.stateFingerprint)
        assertThat(plan(at = now.plusSeconds(1)).stateFingerprint).isEqualTo(plan().stateFingerprint)
    }

    @Test fun `failed five minutes do not exclude unattempted neighboring minutes`() {
        val result = plan(empty.copy(events = (1L..4).map { failure(it, 0, 5) }), selection(0, 30))
        assertThat(result.targets.single().window).isEqualTo(span(5, 30))
        assertThat(result.summary.excludedGroupDurationSeconds).isEqualTo(300)
        assertThat(result.summary.acceptedGroupDurationSeconds).isEqualTo(1500)
    }

    @Test fun `same window groups share actual daily target and Seoul midnight splits it`() {
        val result = plan(selection = selection(-15, 15, setOf(changed, group)))
        assertThat(result.targets.map { it.window }).containsExactly(span(-15, 0), span(0, 15))
        assertThat(result.targets.all { it.expectedGroups == setOf(group, changed) }).isTrue()
        assertThat(result.summary.selectedGroupDurationSeconds).isEqualTo(3600)
        assertThat(result.summary.targetCount).isEqualTo(2)
    }

    @Test fun `reservation ordering and exact event duplication do not change canonical plan`() {
        val first = NaraRangePlanningReservation(9, group, span(0, 30), NaraRangeReservationStatus.HELD)
        val second = first.copy(targetId = 2, status = NaraRangeReservationStatus.NEEDS_REVIEW)
        val event = failure(1, 60, 90)
        val snapshot = empty.copy(events = listOf(event), reservations = listOf(first, second))
        val reverse = snapshot.copy(events = listOf(event, event), reservations = listOf(second, first))
        assertThat(plan(reverse)).isEqualTo(plan(snapshot))
        assertThat(plan(reverse).intervals.first { it.kind == NaraRangeIntervalKind.CONFLICTING }.conflictingTargetId).isEqualTo(2)
        assertThat(result(snapshot.copy(events = listOf(event, event.copy(confirmedAt = now.plusSeconds(1))))))
            .isEqualTo(NaraRangePlanningDecision.Rejected(NaraRangePlanningRejection.INVALID_HISTORY))
    }

    @Test fun `future prefetch certificate never turns into valid evidence later`() {
        val futurePrefetch = evidence(0, 90).copy(verifiedAt = start)
        assertThat(plan(empty.copy(evidence = listOf(futurePrefetch))).targets.single().window).isEqualTo(span(0, 90))
        assertThat(plan(empty.copy(evidence = listOf(futurePrefetch))).noAction).isFalse()
    }

    @Test fun `unsupported years extreme instants fractions future and overlong windows reject without conversion exceptions`() {
        val zone = ZoneId.of("Asia/Seoul")
        for (year in listOf(1999, 2000, 9998, 9999)) {
            val from = LocalDate.of(year, 1, 2).atStartOfDay(zone).toInstant()
            assertThat(
                NaraRangeRequestPlanner.validSelection(NaraRangeSelection(from, from.plusSeconds(60), setOf(group)), 100, Instant.MAX),
            ).isEqualTo(year == 2000 || year == 9998)
        }
        val invalid =
            listOf(
                selection().copy(windowStart = Instant.MIN),
                selection().copy(windowEndExclusive = Instant.MAX),
                selection().copy(windowStart = start.plusNanos(1)),
                selection().copy(windowStart = start.plusSeconds(1)),
                selection().copy(windowEndExclusive = start.plusSeconds(32L * 86400)),
                selection().copy(expectedGroups = emptySet()),
                selection().copy(expectedGroups = setOf(group.copy(queryType = NaraBidNoticeQueryType.BID_NOTICE_NO))),
            )
        invalid.forEach {
            assertThat(result(selection = it)).isEqualTo(NaraRangePlanningDecision.Rejected(NaraRangePlanningRejection.INVALID_INPUT))
        }
        assertThat(result(at = start)).isEqualTo(NaraRangePlanningDecision.Rejected(NaraRangePlanningRejection.INVALID_INPUT))
    }

    @Test fun `row target and response interval limits reject full plan`() {
        assertThat(result(empty.copy(events = List(10001) { failure(1, 0, 1) })))
            .isEqualTo(NaraRangePlanningDecision.Rejected(NaraRangePlanningRejection.LIMIT_EXCEEDED))
        val events = (1L..1001).map { failure(it, (it * 2).toInt(), (it * 2 + 1).toInt()) }
        assertThat(result(empty.copy(events = events), selection(0, 3000)))
            .isEqualTo(NaraRangePlanningDecision.Rejected(NaraRangePlanningRejection.LIMIT_EXCEEDED))
        val many = (1L..6000).map { failure(it, (it * 2).toInt(), (it * 2 + 1).toInt()) }
        assertThat(result(empty.copy(events = many), selection(0, 13000)))
            .isEqualTo(NaraRangePlanningDecision.Rejected(NaraRangePlanningRejection.LIMIT_EXCEEDED))
    }

    @Test fun `body fingerprint ignores group order but binds mode reason size and force value`() {
        val chosen = selection(groups = linkedSetOf(group, changed))

        fun hash(
            selection: NaraRangeSelection = chosen,
            mode: NaraRangeRequestMode = NaraRangeRequestMode.MISSING_ONLY,
            size: Int = 100,
            reason: String = "확인",
            force: Boolean = false,
        ) = NaraRangeRequestPlanner.bodyFingerprint(selection, mode, size, reason, force)
        assertThat(hash(chosen.copy(expectedGroups = linkedSetOf(changed, group)))).isEqualTo(hash())
        assertThat(hash(mode = NaraRangeRequestMode.FORCE)).isNotEqualTo(hash())
        assertThat(hash(reason = "다른 사유")).isNotEqualTo(hash())
        assertThat(hash(size = 99)).isNotEqualTo(hash())
        assertThat(hash(force = true)).isNotEqualTo(hash())
    }
}
