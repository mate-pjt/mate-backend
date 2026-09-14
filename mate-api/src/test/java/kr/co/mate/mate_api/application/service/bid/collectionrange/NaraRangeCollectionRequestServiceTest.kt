package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.adapter.out.airflow.AirflowAvailabilityAdapter
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewConfirmation
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRequestResult
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageManagedScopePort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageScopeOrigin
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAdmissionCounts
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangePlanningSnapshotPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRequestLookupPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeStoredRequest
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeRequestSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.ManualCollectionAvailabilityPort
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanningSnapshot
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestPlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestPlanner
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import kr.co.mate.mate_api.global.config.properties.NaraRangeCollectionProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import kr.co.mate.mate_api.global.exception.RuntimeFeatureErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class NaraRangeCollectionRequestServiceTest {
    private val now = Instant.parse("2026-09-10T00:00:00Z")
    private var current = now
    private val clock =
        object : Clock() {
            override fun instant(): Instant = current

            override fun getZone(): ZoneId = ZoneOffset.UTC

            override fun withZone(zone: ZoneId): Clock = Clock.fixed(current, zone)
        }
    private val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
    private val selection = NaraRangeSelection(now.minusSeconds(1800), now, setOf(group))
    private val empty = NaraRangePlanningSnapshot(emptyList(), emptyList(), emptyList())
    private val plan = NaraRangeRequestPlanner.plan(selection, NaraRangeRequestMode.MISSING_ONLY, 100, empty, now).requireRangePlan()
    private val command =
        NaraRangeCreateCommand(
            "00000000-0000-0000-0000-000000000001",
            selection,
            NaraRangeRequestMode.MISSING_ONLY,
            100,
            "  접수 확인  ",
            false,
            NaraRangePreviewConfirmation(now, plan.stateFingerprint),
            "service-a",
        )
    private val calls = mutableListOf<String>()
    private var stored: NaraRangeStoredRequest? = null
    private var counts = NaraRangeAdmissionCounts(0, 0)
    private var afterGroup: () -> Unit = {}
    private var queueDeadline: Instant? = null
    private var scopeWindow: NaraCoverageInterval? = null
    private val lookup =
        object : NaraRangeRequestLookupPort {
            override fun findByKey(requestKey: String): NaraRangeStoredRequest? {
                calls += "key"
                return stored
            }

            override fun findById(requestId: Long): NaraRangeStoredRequest? = stored
        }
    private val reservations =
        object : NaraRangeReservationPort {
            override fun lockActor(actor: String) {
                calls += "actor"
            }

            override fun lockGroups(groups: Set<NaraCollectionCoverageGroup>) {
                calls += "group"
                afterGroup()
            }

            override fun countAdmission(
                actor: String,
                asOf: Instant,
            ): NaraRangeAdmissionCounts {
                calls += "quota"
                assertThat(asOf).isEqualTo(current)
                return counts
            }

            override fun insertRequest(command: NaraRangeRequestSaveCommand): Long {
                calls += "insert"
                stored =
                    NaraRangeStoredRequest(
                        NaraRangeRequestResult(
                            1,
                            command.requestKey,
                            NaraRangeRequestStatus.ACCEPTED,
                            command.acceptedAt,
                            command.actor,
                            command.plan.selection,
                            command.plan.mode,
                            command.plan.pageSize,
                            command.reason,
                            command.forceConfirmed,
                            command.plan.summary,
                        ),
                        command.bodyFingerprint,
                    )
                return 1
            }

            override fun savePlan(
                requestId: Long,
                plan: NaraRangeRequestPlan,
                queueDeadlineAt: Instant,
            ) {
                calls += "plan"
                queueDeadline = queueDeadlineAt
            }
        }
    private val snapshots =
        NaraRangePlanningSnapshotPort { _, asOf ->
            calls += "snapshot"
            assertThat(asOf).isEqualTo(current)
            empty
        }
    private val scopes =
        object : NaraCoverageManagedScopePort {
            override fun registerManagedScope(
                origin: NaraCoverageScopeOrigin,
                originKey: String,
                interval: NaraCoverageInterval,
                groups: Set<NaraCollectionCoverageGroup>,
                acceptedAt: Instant,
            ) {
                calls += "scope"
                assertThat(origin).isEqualTo(NaraCoverageScopeOrigin.BACKFILL_REQUEST)
                assertThat(originKey).isEqualTo("1")
                assertThat(groups).containsExactly(group)
                assertThat(acceptedAt).isEqualTo(current)
                scopeWindow = interval
            }
        }

    private fun service(
        properties: NaraRangeCollectionProperties = NaraRangeCollectionProperties(true),
        availability: ManualCollectionAvailabilityPort = ManualCollectionAvailabilityPort {},
    ) = NaraRangeCollectionRequestService(reservations, lookup, snapshots, scopes, properties, clock, availability)

    private fun disabledAvailability() =
        AirflowAvailabilityAdapter(
            AirflowProperties(
                manualDagId = "unused",
                purchaseItemManualDagId = "unused",
                connectTimeout = Duration.ofSeconds(3),
                readTimeout = Duration.ofSeconds(10),
                retryDelay = 0,
                enabled = false,
            ),
        )

    @Test fun `disabled runtime rejects a new request before reading or writing any collection state`() {
        val blockedReservations = mock(NaraRangeReservationPort::class.java)
        val blockedLookup = mock(NaraRangeRequestLookupPort::class.java)
        val blockedSnapshots = mock(NaraRangePlanningSnapshotPort::class.java)
        val blockedScopes = mock(NaraCoverageManagedScopePort::class.java)
        val denied =
            NaraRangeCollectionRequestService(
                blockedReservations,
                blockedLookup,
                blockedSnapshots,
                blockedScopes,
                NaraRangeCollectionProperties(true),
                clock,
                disabledAvailability(),
            )

        assertThat(assertThrows<MateException> { denied.create(command) }.errorCode)
            .isEqualTo(RuntimeFeatureErrorCode.MANUAL_COLLECTION_DISABLED)
        verifyNoInteractions(blockedReservations, blockedLookup, blockedSnapshots, blockedScopes)
        assertThat(calls).isEmpty()
        assertThat(stored).isNull()
        assertThat(queueDeadline).isNull()
        assertThat(scopeWindow).isNull()
    }

    @Test fun `disabled runtime rejects the same request before looking up its committed result`() {
        service().create(command)
        val original = stored
        calls.clear()
        val denied = service(availability = disabledAvailability())

        assertThat(assertThrows<MateException> { denied.create(command) }.errorCode)
            .isEqualTo(RuntimeFeatureErrorCode.MANUAL_COLLECTION_DISABLED)
        assertThat(calls).isEmpty()
        assertThat(stored).isSameAs(original)
    }

    @Test fun `same key same normalized body restores before disabled expiry and quota`() {
        val first = service().create(command)
        calls.clear()
        current = now.plusSeconds(1000)
        counts = NaraRangeAdmissionCounts(100, 100)
        val restored =
            service(
                NaraRangeCollectionProperties(false),
            ).create(command.copy(reason = command.reason.trim(), actor = "other-service"))
        assertThat(restored).isEqualTo(first)
        assertThat(calls).containsExactly("key")
        assertThat(assertThrows<MateException> { service().create(command.copy(reason = "다른 사유")) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.REQUEST_KEY_CONFLICT)
    }

    @Test fun `cross actor winner committed during group wait restores before fresh plan or quota`() {
        val first = service().create(command)
        val winningRow = stored
        stored = null
        calls.clear()
        afterGroup = {
            stored = winningRow
            current = now.plusSeconds(1000)
        }
        counts = NaraRangeAdmissionCounts(100, 100)
        assertThat(service().create(command.copy(actor = "other-service"))).isEqualTo(first)
        assertThat(calls).containsExactly("key", "actor", "key", "group", "key")
    }

    @Test fun `waiting past preview expiry uses clock after locks and writes nothing`() {
        afterGroup = { current = now.plusSeconds(121) }
        assertThat(assertThrows<MateException> { service().create(command) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.PREVIEW_EXPIRED)
        assertThat(calls).containsExactly("key", "actor", "key", "group", "key", "quota")
        assertThat(stored).isNull()
        assertThat(scopeWindow).isNull()
    }

    @Test fun `fixed queue deadline and original selection are persisted only after winning insert`() {
        afterGroup = { current = now.plusSeconds(60) }
        val result = service(NaraRangeCollectionProperties(true, 30)).create(command)
        assertThat(result.acceptedAt).isEqualTo(now.plusSeconds(60))
        assertThat(result.reason).isEqualTo("접수 확인")
        assertThat(queueDeadline).isEqualTo(current.plusSeconds(30 * 86400L))
        assertThat(scopeWindow).isEqualTo(NaraCoverageInterval(selection.windowStart, selection.windowEndExclusive))
        assertThat(calls).containsExactly("key", "actor", "key", "group", "key", "quota", "snapshot", "insert", "plan", "scope")
    }

    @Test fun `body preview force and quota errors never create a reservation`() {
        assertThat(
            assertThrows<MateException> { service().create(command.copy(selection = selection.copy(windowStart = Instant.MIN))) }.errorCode,
        ).isEqualTo(NaraRangeCollectionErrorCode.INVALID_INPUT)
        assertThat(calls).isEmpty()
        assertThat(assertThrows<MateException> { service().create(command.copy(forceConfirmed = true)) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.STALE_PLAN)
        assertThat(
            assertThrows<MateException> {
                service().create(command.copy(preview = command.preview.copy(stateFingerprint = "0".repeat(64))))
            }.errorCode,
        ).isEqualTo(NaraRangeCollectionErrorCode.STALE_PLAN)
        counts = NaraRangeAdmissionCounts(10, 0)
        assertThat(assertThrows<MateException> { service().create(command) }.errorCode).isEqualTo(NaraRangeCollectionErrorCode.RATE_LIMITED)
        assertThat(stored).isNull()
        assertThat(scopeWindow).isNull()
    }

    @Test fun `queue property bounds and actor admission bounds are explicit`() {
        assertThat(NaraRangeCollectionProperties(true, 1).queueDeadlineDays).isOne()
        assertThat(NaraRangeCollectionProperties(true, 30).queueDeadlineDays).isEqualTo(30)
        for (days in listOf(0, 31)) assertThrows<IllegalArgumentException> { NaraRangeCollectionProperties(true, days) }
        assertThrows<IllegalArgumentException> { NaraRangeCollectionProperties(true, maxRequestsPerMinute = 0) }
        assertThrows<IllegalArgumentException> { NaraRangeCollectionProperties(true, maxActiveRequestsPerActor = 0) }
    }
}
