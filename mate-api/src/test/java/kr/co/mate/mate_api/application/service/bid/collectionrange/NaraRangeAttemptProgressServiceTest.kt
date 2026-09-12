package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAcceptedPageGroupSnapshot
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAcceptedPageSnapshot
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptProgressQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationState
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeProgressValidity
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAcceptedPageProgressPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDetailReadPort
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetIdentity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseRenewalState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class NaraRangeAttemptProgressServiceTest {
    private val now = Instant.parse("2026-09-10T00:00:00Z")
    private val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
    private val identity =
        NaraRangeAttemptTargetIdentity(
            1,
            2,
            NaraCollectionCoveragePlan(1, now.minusSeconds(1800), now, 100, setOf(group)),
            now.plusSeconds(86400),
        )
    private val prepared = NaraRangeAttemptBinding(3, identity, 1, "dag", "run", now, NaraRangeAttemptStatus.PREPARED, null)
    private val claim = NaraRangeClaimBinding(UUID.randomUUID(), 1, 4, now, now.plusSeconds(120), now.plusSeconds(1800), mapOf(group to 0L))
    private val claimed =
        prepared.copy(
            status = NaraRangeAttemptStatus.CLAIMED,
            claim = claim,
            leaseRenewal = NaraRangeLeaseRenewalState(claim.leaseExpiresAt, 0, null, null),
        )
    private val target = NaraRangeAttemptTargetState(identity, NaraRangeTargetStatus.RUNNING, 3, true)
    private val snapshot =
        NaraRangeAcceptedPageSnapshot(
            4,
            identity.coveragePlan,
            NaraCollectionRunOperationStatus.PENDING,
            listOf(NaraRangeAcceptedPageGroupSnapshot(group, emptyList())),
        )
    private val query = NaraRangeAttemptProgressQuery(1, 2, 3)
    private val attempts = mock(NaraRangeAttemptPort::class.java)
    private val pages = mock(NaraRangeAcceptedPageProgressPort::class.java)
    private val details = mock(NaraRangeDetailReadPort::class.java)

    private fun service(at: Instant = now) = NaraRangeAttemptProgressService(attempts, pages, Clock.fixed(at, ZoneOffset.UTC), details)

    private fun stored(
        binding: NaraRangeAttemptBinding = claimed,
        current: NaraRangeAttemptTargetState = target,
    ) {
        `when`(attempts.findTarget(2)).thenReturn(current)
        `when`(attempts.findAttempt(3)).thenReturn(binding)
        `when`(pages.read(4)).thenReturn(snapshot)
        `when`(
            details.operations(4),
        ).thenReturn(listOf(NaraRangeOperationState(NaraCollectionRunOperation.BID_NOTICE_LIST, snapshot.operationStatus)))
    }

    @Test fun `prepared returns explicit absence without fetching a fake run snapshot`() {
        stored(prepared, target.copy(status = NaraRangeTargetStatus.QUEUED))
        val result = service().getProgress(query)
        assertThat(result.currentValidity).isEqualTo(NaraRangeProgressValidity.NOT_CLAIMED)
        assertThat(result.runId).isNull()
        assertThat(result.claim).isNull()
        assertThat(result.lease).isNull()
        assertThat(result.acceptedPageSnapshot).isNull()
        assertThat(result.operationStates).isNull()
        stored(prepared, target.copy(status = NaraRangeTargetStatus.QUEUED, currentAttemptId = null, allGroupsHeld = false))
        val historical = service().getProgress(query)
        assertThat(historical.isCurrentAttempt).isFalse()
        assertThat(historical.currentValidity).isEqualTo(NaraRangeProgressValidity.NOT_CLAIMED)
        verifyNoInteractions(pages)
    }

    @Test fun `bound progress keeps initial claim and current lease separate with zero and maximum sequences`() {
        stored()
        val first = service().getProgress(query)
        assertThat(first.lease!!.lastRenewalSequence).isZero()
        assertThat(first.lease!!.nextRenewalSequence).isEqualTo(1)
        assertThat(first.lease!!.lastRenewalKey).isNull()
        val last = claimed.copy(leaseRenewal = NaraRangeLeaseRenewalState(now.plusSeconds(300), Long.MAX_VALUE, UUID.randomUUID(), now))
        stored(last)
        val result = service(now.plusSeconds(150)).getProgress(query)
        assertThat(result.currentValidity).isEqualTo(NaraRangeProgressValidity.VALID)
        assertThat(result.claim!!.leaseExpiresAt).isEqualTo(now.plusSeconds(120))
        assertThat(result.lease!!.currentLeaseExpiresAt).isEqualTo(now.plusSeconds(300))
        assertThat(result.lease!!.nextRenewalSequence).isNull()
        assertThat(result.acceptedPageSnapshot).isEqualTo(snapshot)
    }

    @Test fun `expiry reset and inactive pointer preserve readable history without changing claim`() {
        stored()
        assertThat(service(now.plusSeconds(120)).getProgress(query).currentValidity).isEqualTo(NaraRangeProgressValidity.LEASE_EXPIRED)
        assertThat(service(now.plusSeconds(1800)).getProgress(query).currentValidity).isEqualTo(NaraRangeProgressValidity.HARD_DEADLINE)
        `when`(attempts.hasResetAfterClaim(claimed)).thenReturn(true)
        assertThat(service().getProgress(query).currentValidity).isEqualTo(NaraRangeProgressValidity.RESET)
        for (current in listOf(
            target.copy(currentAttemptId = null),
            target.copy(currentAttemptId = 9),
            target.copy(allGroupsHeld = false),
            target.copy(requestActive = false),
        )) {
            stored(current = current)
            val result = service().getProgress(query)
            assertThat(result.currentValidity).isEqualTo(NaraRangeProgressValidity.INACTIVE)
            assertThat(result.runId).isEqualTo(4)
        }
    }

    @Test fun `invalid input absent rows and other context have distinct safe failures`() {
        assertThat(error { service().getProgress(query.copy(attemptId = 0)) }).isEqualTo(NaraRangeCollectionErrorCode.INVALID_INPUT)
        assertThat(error { service().getProgress(query) }).isEqualTo(NaraRangeCollectionErrorCode.NOT_FOUND)
        `when`(attempts.findTarget(2)).thenReturn(target)
        assertThat(error { service().getProgress(query) }).isEqualTo(NaraRangeCollectionErrorCode.NOT_FOUND)
        stored()
        assertThat(error { service().getProgress(query.copy(requestId = 9)) }).isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        stored(claimed.copy(targetIdentity = identity.copy(targetId = 9)))
        assertThat(error { service().getProgress(query) }).isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
    }

    @Test fun `plan or run mismatch and missing current lease refuse the entire result`() {
        stored()
        for (changed in listOf(snapshot.copy(runId = 9), snapshot.copy(coveragePlan = identity.coveragePlan.copy(pageSize = 200)))) {
            `when`(pages.read(4)).thenReturn(changed)
            assertThat(error { service().getProgress(query) }).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        }
        stored(claimed.copy(leaseRenewal = null))
        assertThat(error { service().getProgress(query) }).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        stored(current = target.copy(identity = identity.copy(coveragePlan = identity.coveragePlan.copy(pageSize = 200))))
        assertThat(error { service().getProgress(query) }).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
    }

    private fun error(action: () -> Unit) = assertThrows<MateException> { action() }.errorCode
}
