package kr.co.mate.mate_api.application.service.bid.collectioncoverage

import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageQuery
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageManagedScope
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageQueryAttempt
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageQueryEvidence
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageQueryPort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageQuerySnapshot
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageQueryStatus
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageScopeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.config.properties.NaraCollectionCoverageProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class NaraCoverageQueryServiceTest {
    private val date = LocalDate.parse("2026-09-09")
    private val start = Instant.parse("2026-09-08T15:00:00Z")
    private val now = start.plusSeconds(86400)
    private val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
    private val changed = group.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT)
    private val query = NaraCoverageQuery(date, date, BidType.CONSTRUCTION)

    private fun span(
        from: Long,
        to: Long,
    ) = NaraCoverageInterval(start.plusSeconds(from * 60), start.plusSeconds(to * 60))

    private fun proof(
        id: Long,
        from: Long,
        to: Long,
        verifiedAt: Instant = now,
    ) = NaraCoverageQueryEvidence(id, group, span(from, to), verifiedAt, 1, 0)

    private var calls = 0

    private fun service(
        snapshot: NaraCoverageQuerySnapshot,
        clockAt: Instant = now,
        properties: NaraCollectionCoverageProperties = NaraCollectionCoverageProperties(),
    ): NaraCoverageQueryService {
        val port =
            object : NaraCoverageQueryPort {
                override fun read(
                    interval: NaraCoverageInterval,
                    groups: Set<NaraCollectionCoverageGroup>,
                    asOf: Instant,
                ): NaraCoverageQuerySnapshot {
                    calls++
                    assertThat(groups).containsExactlyInAnyOrder(group, changed)
                    assertThat(asOf).isEqualTo(clockAt)
                    return snapshot
                }
            }
        return NaraCoverageQueryService(port, properties, Clock.fixed(clockAt, ZoneOffset.UTC))
    }

    @Test fun `two overlapping proofs form exact union with stable evidence references and partial scope`() {
        val result =
            service(
                NaraCoverageQuerySnapshot(
                    listOf(NaraCoverageManagedScope(group, span(15, 30))),
                    listOf(proof(1, 0, 20), proof(2, 18, 30)),
                    emptyList(),
                ),
            ).getDay(query)
        val slot = result.slots.first()
        assertThat(result.slots).hasSize(48)
        assertThat(calls).isOne()
        assertThat(slot.scopeStatus).isEqualTo(NaraCoverageScopeStatus.PARTIAL)
        assertThat(slot.coverageStatus).isEqualTo(NaraCoverageQueryStatus.VERIFIED)
        val selected = slot.groups.first { it.group == group }
        assertThat(selected.coveredIntervals.map { it.interval }).containsExactly(span(15, 18), span(18, 20), span(20, 30))
        assertThat(selected.coveredIntervals[1].evidenceIds).containsExactly(proof(1, 0, 20).evidenceId, proof(2, 18, 30).evidenceId)
        assertThat(selected.missingIntervals).isEmpty()
        assertThat(slot.groups.first { it.group == changed }.coverageStatus).isEqualTo(NaraCoverageQueryStatus.NOT_APPLICABLE)
    }

    @Test fun `latest failure cannot hide older active run and aggregate counts distinct runs`() {
        val active = NaraCoverageQueryAttempt(1, group, span(0, 30), NaraCollectionRunStatus.RUNNING, start.plusSeconds(3600), false)
        val failure = active.copy(runId = 2, status = NaraCollectionRunStatus.FAILED, startedAt = start.plusSeconds(7200))
        val legacy = active.copy(runId = 3, legacy = true, startedAt = start.plusSeconds(9000))
        val result =
            service(NaraCoverageQuerySnapshot(emptyList(), emptyList(), listOf(active, active.copy(group = changed), failure, legacy)))
                .getDay(query)
                .slots
                .first()
        assertThat(result.activeAttemptCount).isEqualTo(2)
        val selected = result.groups.first { it.group == group }
        assertThat(selected.latestAttempt!!.runId).isEqualTo(2)
        assertThat(selected.unverifiedAttempt!!.runId).isEqualTo(3)
        assertThat(selected.activeAttemptCount).isEqualTo(2)
        assertThat(selected.coverageStatus).isEqualTo(NaraCoverageQueryStatus.NOT_APPLICABLE)
    }

    @Test fun `future prefetch proof never becomes valid on a later date`() {
        val snapshot =
            NaraCoverageQuerySnapshot(
                listOf(NaraCoverageManagedScope(group, span(0, 30))),
                listOf(proof(1, 0, 30, start.minusSeconds(1))),
                emptyList(),
            )
        val result = service(snapshot).getDay(query)
        assertThat(result.evidence).isEmpty()
        assertThat(result.slots.first().coverageStatus).isEqualTo(NaraCoverageQueryStatus.MISSING)
        assertThat(
            result.slots
                .first()
                .groups
                .first()
                .lastSuccess,
        ).isNull()
    }

    @Test fun `range durations sum selected groups not wallclock and query reads once`() {
        val snapshot = NaraCoverageQuerySnapshot(emptyList(), listOf(proof(1, 0, 30), proof(2, 0, 30)), emptyList())
        val result = service(snapshot, properties = NaraCollectionCoverageProperties(start)).getRange(query)
        val summary = result.days.single().listCoverage
        assertThat(calls).isOne()
        assertThat(summary.managedDurationSeconds).isEqualTo(172800)
        assertThat(summary.coveredDurationSeconds).isEqualTo(1800)
        assertThat(summary.missingDurationSeconds).isEqualTo(171000)
        assertThat(summary.coverageStatus).isEqualTo(NaraCoverageQueryStatus.PARTIAL)
    }

    @Test fun `null grace keeps accepted scope eligible but fractional current minute waits`() {
        val asOf = start.plusNanos(500_000_000)
        val result =
            service(
                NaraCoverageQuerySnapshot(listOf(NaraCoverageManagedScope(group, span(0, 30))), emptyList(), emptyList()),
                asOf,
            ).getDay(query)
        assertThat(result.context.asOf).isEqualTo(asOf)
        assertThat(result.context.graceSeconds).isNull()
        assertThat(result.context.operationalConfigured).isFalse()
        val selected =
            result.slots
                .first()
                .groups
                .first()
        assertThat(selected.graceIntervals).containsExactly(span(0, 1))
        assertThat(selected.futureIntervals).containsExactly(span(1, 30))
        assertThat(selected.missingIntervals).isEmpty()
    }

    @Test fun `reference limit refuses whole response instead of truncating verified proof`() {
        val snapshot =
            NaraCoverageQuerySnapshot(
                listOf(NaraCoverageManagedScope(group, span(0, 1440))),
                (1L..700L).map { proof(it, 0, 1440) },
                emptyList(),
            )
        assertThat(assertThrows<MateException> { service(snapshot).getDay(query) }.errorCode)
            .isEqualTo(NaraCollectionCoverageErrorCode.QUERY_LIMIT_EXCEEDED)
    }

    @Test fun `93 days allowed and reversed or 94 days rejected`() {
        assertThat(NaraCoverageQuery(date, date.plusDays(92)).expectedGroups).hasSize(6)
        assertThrows<MateException> { NaraCoverageQuery(date, date.plusDays(93)) }
        assertThrows<MateException> { NaraCoverageQuery(date, date.minusDays(1)) }
        assertThrows<MateException> {
            service(NaraCoverageQuerySnapshot(emptyList(), emptyList(), emptyList())).getDay(query.copy(endDate = date.plusDays(1)))
        }
    }

    @Test fun `supported query years preserve four digit dates and fixed Seoul days`() {
        listOf("2000-01-01", "9998-12-31").forEach {
            val supported = LocalDate.parse(it)
            assertThat(NaraCoverageQuery(supported, supported).startDate).isEqualTo(supported)
        }
        listOf("1999-12-31", "9999-01-01").forEach {
            val unsupported = LocalDate.parse(it)
            assertThat(assertThrows<MateException> { NaraCoverageQuery(unsupported, unsupported) }.errorCode)
                .isEqualTo(NaraCollectionCoverageErrorCode.INVALID_QUERY)
        }
    }
}
