package kr.co.mate.mate_api.domain.bid.entity.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetIdentity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseRenewalState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteFencePolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteRejection
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class NaraRangeWriteFencePolicyTest {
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
    private val claim = NaraRangeClaimBinding(UUID.randomUUID(), 1, 4, now, now.plusSeconds(120), now.plusSeconds(1800), mapOf(group to 0L))
    private val binding = NaraRangeAttemptBinding(3, identity, 1, "dag", "run", now, NaraRangeAttemptStatus.CLAIMED, claim)
    private val target = NaraRangeAttemptTargetState(identity, NaraRangeTargetStatus.RUNNING, 3, true)
    private val owner = NaraRangeWriteOwnership(3, 4, claim.claimKey, 1)

    @Test fun `every owner component and missing owner fail closed`() {
        for (value in listOf(
            null,
            owner.copy(attemptId = 5),
            owner.copy(runId = 5),
            owner.copy(generation = 2),
            owner.copy(claimKey = UUID.randomUUID()),
        )) {
            assertThat(
                NaraRangeWriteFencePolicy.rejection(binding, target, value, false, true, now),
            ).isEqualTo(NaraRangeWriteRejection.IDENTITY)
        }
        assertThat(NaraRangeWriteFencePolicy.rejection(binding, target, owner, false, true, now)).isNull()
    }

    @Test fun `inactive pointer reservation request or operation never grants writing`() {
        for (value in listOf(
            target.copy(currentAttemptId = null),
            target.copy(currentAttemptId = 5),
            target.copy(allGroupsHeld = false),
            target.copy(requestActive = false),
            target.copy(status = NaraRangeTargetStatus.QUEUED),
        )) {
            assertThat(
                NaraRangeWriteFencePolicy.rejection(binding, value, owner, false, true, now),
            ).isEqualTo(NaraRangeWriteRejection.INACTIVE)
        }
        assertThat(
            NaraRangeWriteFencePolicy.rejection(binding, target, owner, false, false, now),
        ).isEqualTo(NaraRangeWriteRejection.INACTIVE)
        assertThat(NaraRangeWriteFencePolicy.rejection(binding, target, owner, true, true, now)).isEqualTo(NaraRangeWriteRejection.RESET)
    }

    @Test fun `fresh server time includes exact expiry and rejects preclaim clock`() {
        val cases =
            mapOf(
                now.minusNanos(1) to NaraRangeWriteRejection.NOT_STARTED,
                now.plusSeconds(120) to NaraRangeWriteRejection.LEASE_EXPIRED,
                now.plusSeconds(1800) to NaraRangeWriteRejection.HARD_DEADLINE,
            )
        cases.forEach { (at, reason) ->
            assertThat(NaraRangeWriteFencePolicy.rejection(binding, target, owner, false, true, at)).isEqualTo(reason)
        }
        assertThat(NaraRangeWriteFencePolicy.rejection(binding, target, owner, false, true, now.plusSeconds(120).minusNanos(1))).isNull()
    }

    @Test fun `renewed lease not initial lease determines current authority`() {
        val renewed =
            binding.copy(
                leaseRenewal = NaraRangeLeaseRenewalState(now.plusSeconds(300), 1, UUID.randomUUID(), now.plusSeconds(60)),
            )
        assertThat(NaraRangeWriteFencePolicy.rejection(renewed, target, owner, false, true, now.plusSeconds(150))).isNull()
        assertThat(NaraRangeWriteFencePolicy.rejection(renewed, target, owner, false, true, now.plusSeconds(300)))
            .isEqualTo(NaraRangeWriteRejection.LEASE_EXPIRED)
    }

    @Test fun `incomplete binding and different target plan are not authority`() {
        assertThat(NaraRangeWriteFencePolicy.rejection(binding.copy(claim = null), target, owner, false, true, now))
            .isEqualTo(NaraRangeWriteRejection.IDENTITY)
        assertThat(NaraRangeWriteFencePolicy.rejection(binding.copy(leaseRenewal = null), target, owner, false, true, now))
            .isEqualTo(NaraRangeWriteRejection.IDENTITY)
        assertThat(
            NaraRangeWriteFencePolicy.rejection(binding, target.copy(identity = identity.copy(requestId = 9)), owner, false, true, now),
        ).isEqualTo(NaraRangeWriteRejection.IDENTITY)
    }
}
