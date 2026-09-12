package kr.co.mate.mate_api.domain.bid.entity.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBindingPolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetIdentity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimValidity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseCurrentValidity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseRenewalPolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseRenewalState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRenewalRequestKind
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class NaraRangeLeaseRenewalPolicyTest {
    private val now = Instant.parse("2026-09-10T00:00:00Z")
    private val key = UUID.randomUUID()
    private val state = NaraRangeLeaseRenewalState(now.plusSeconds(120), 3, key, now)

    @Test fun `only last exact replay and next sequence are supported`() {
        assertThat(NaraRangeLeaseRenewalPolicy.classify(state, 3, key)).isEqualTo(NaraRangeRenewalRequestKind.REPLAY)
        assertThat(NaraRangeLeaseRenewalPolicy.classify(state, 4, UUID.randomUUID())).isEqualTo(NaraRangeRenewalRequestKind.NEXT)
        for ((sequence, requestKey) in listOf(0L to key, 2L to key, 3L to UUID.randomUUID(), 5L to key)) {
            assertThat(NaraRangeLeaseRenewalPolicy.classify(state, sequence, requestKey)).isEqualTo(NaraRangeRenewalRequestKind.CONFLICT)
        }
    }

    @Test fun `maximum sequence supports replay but cannot overflow into next request`() {
        val maximum = state.copy(sequence = Long.MAX_VALUE)
        assertThat(NaraRangeLeaseRenewalPolicy.classify(maximum, Long.MAX_VALUE, key)).isEqualTo(NaraRangeRenewalRequestKind.REPLAY)
        for (sequence in listOf(Long.MIN_VALUE, Long.MAX_VALUE, 1L)) {
            assertThat(NaraRangeLeaseRenewalPolicy.classify(maximum, sequence, UUID.randomUUID()))
                .isEqualTo(NaraRangeRenewalRequestKind.CONFLICT)
        }
    }

    @Test fun `renewal never shrinks and cannot exceed immutable hard deadline`() {
        assertThat(NaraRangeLeaseRenewalPolicy.nextExpiry(state, now.plusSeconds(1800), now.plusSeconds(10), 30))
            .isEqualTo(now.plusSeconds(120))
        assertThat(NaraRangeLeaseRenewalPolicy.nextExpiry(state, now.plusSeconds(1800), now.plusSeconds(100), 120))
            .isEqualTo(now.plusSeconds(220))
        assertThat(NaraRangeLeaseRenewalPolicy.nextExpiry(state, now.plusSeconds(150), now.plusSeconds(100), 120))
            .isEqualTo(now.plusSeconds(150))
    }

    @Test fun `current lease validity is distinct from original claim and reset or inactivity`() {
        val group = NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
        val identity =
            NaraRangeAttemptTargetIdentity(
                1,
                2,
                NaraCollectionCoveragePlan(1, now.minusSeconds(1800), now, 100, setOf(group)),
                now.plusSeconds(86400),
            )
        val claim = NaraRangeClaimBinding(key, 1, 4, now, now.plusSeconds(60), now.plusSeconds(1800), mapOf(group to 0L))
        val binding = NaraRangeAttemptBinding(3, identity, 1, "dag", "run", now, NaraRangeAttemptStatus.CLAIMED, claim, state)
        assertThat(NaraRangeAttemptBindingPolicy.validity(binding, now.plusSeconds(90))).isEqualTo(NaraRangeClaimValidity.VALID)
        assertThat(NaraRangeLeaseRenewalPolicy.validity(binding, true, false, now.plusSeconds(90)))
            .isEqualTo(NaraRangeLeaseCurrentValidity.VALID)
        assertThat(NaraRangeLeaseRenewalPolicy.validity(binding, true, false, now.plusSeconds(120)))
            .isEqualTo(NaraRangeLeaseCurrentValidity.LEASE_EXPIRED)
        assertThat(NaraRangeLeaseRenewalPolicy.validity(binding, true, false, now.plusSeconds(1800)))
            .isEqualTo(NaraRangeLeaseCurrentValidity.HARD_DEADLINE)
        assertThat(NaraRangeLeaseRenewalPolicy.validity(binding, true, true, now)).isEqualTo(NaraRangeLeaseCurrentValidity.RESET)
        assertThat(NaraRangeLeaseRenewalPolicy.validity(binding, false, true, now)).isEqualTo(NaraRangeLeaseCurrentValidity.INACTIVE)
        assertThat(binding.claim).isEqualTo(claim)
    }
}
