package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeNotice
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeNoticesQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationState
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDetailReadPort
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetIdentity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseRenewalState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Instant
import java.util.UUID

class NaraRangeDetailReadServiceTest {
    private val now = Instant.parse("2026-09-01T01:00:00Z")
    private val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
    private val identity =
        NaraRangeAttemptTargetIdentity(
            1,
            2,
            NaraCollectionCoveragePlan(1, now, now.plusSeconds(60), 10, setOf(group)),
            now.plusSeconds(3600),
            NaraRangeCollectionProfile.LIST_WITH_DETAILS,
        )
    private val claim = NaraRangeClaimBinding(UUID.randomUUID(), 1, 4, now, now.plusSeconds(120), now.plusSeconds(1800), mapOf(group to 0L))
    private val binding =
        NaraRangeAttemptBinding(
            3,
            identity,
            1,
            "dag",
            "run",
            now,
            NaraRangeAttemptStatus.CLAIMED,
            claim,
            NaraRangeLeaseRenewalState(claim.leaseExpiresAt, 0, null, null),
        )
    private val target = NaraRangeAttemptTargetState(identity, NaraRangeTargetStatus.RUNNING, 3, true)
    private val attempts = mock(NaraRangeAttemptPort::class.java)
    private val details = mock(NaraRangeDetailReadPort::class.java)
    private val service = NaraRangeDetailReadService(attempts, details)
    private val query = NaraRangeNoticesQuery(1, 2, 3, limit = 1)
    private val states =
        identity.collectionProfile.expectedOperations(setOf(BidType.CONSTRUCTION)).map {
            NaraRangeOperationState(
                it,
                if (it ==
                    NaraCollectionRunOperation.BID_NOTICE_LIST
                ) {
                    NaraCollectionRunOperationStatus.COMPLETED
                } else {
                    NaraCollectionRunOperationStatus.PENDING
                },
            )
        }

    private fun setup() {
        `when`(attempts.findTarget(2)).thenReturn(target)
        `when`(attempts.findAttempt(3)).thenReturn(binding)
        `when`(details.operations(4)).thenReturn(states)
    }

    @Test fun `reads one lookahead and returns last emitted cursor only when another page exists`() {
        setup()
        val a = NaraRangeNotice(10, "notice-a", "000", BidType.CONSTRUCTION)
        val b = NaraRangeNotice(11, "notice-b", "000", BidType.CONSTRUCTION)
        `when`(details.notices(4, null, 2)).thenReturn(listOf(a, b))
        val result = service.notices(query)
        assertThat(result.notices).containsExactly(a)
        assertThat(result.nextAfterBidNoticeId).isEqualTo(10)
        assertThat(result.hasNext).isTrue()
        `when`(details.notices(4, 10, 2)).thenReturn(listOf(b))
        val last = service.notices(query.copy(afterBidNoticeId = 10))
        assertThat(last.nextAfterBidNoticeId).isNull()
        assertThat(last.hasNext).isFalse()
        verify(details).notices(4, 10, 2)
    }

    @Test fun `completed empty list returns empty without manufacturing a notice`() {
        setup()
        `when`(details.notices(4, null, 2)).thenReturn(emptyList())
        val result = service.notices(query)
        assertThat(result.notices).isEmpty()
        assertThat(result.hasNext).isFalse()
        assertThat(result.nextAfterBidNoticeId).isNull()
    }

    @Test fun `pending list does not expose a partial membership`() {
        setup()
        `when`(details.operations(4)).thenReturn(states.map { it.copy(status = NaraCollectionRunOperationStatus.PENDING) })
        assertThrows<MateException> { service.notices(query) }
    }

    @Test fun `missing operation cannot be inferred pending`() {
        setup()
        `when`(details.operations(4)).thenReturn(states.dropLast(1))
        assertThrows<MateException> { service.notices(query) }
    }

    @Test fun `foreign request and invalid cursor are rejected`() {
        setup()
        assertThrows<MateException> { service.notices(query.copy(requestId = 99)) }
        assertThrows<MateException> { service.notices(query.copy(afterBidNoticeId = 0)) }
        assertThrows<MateException> { service.notices(query.copy(limit = 1001)) }
    }
}
