package kr.co.mate.mate_api.domain.bid.entity.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBindingPolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetIdentity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimValidity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseRenewalState
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.config.properties.NaraRangeCollectionProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.util.UUID

class NaraRangeAttemptBindingTest {
    private val now = Instant.parse("2026-09-10T00:00:00Z")
    private val identity =
        NaraRangeAttemptTargetIdentity(
            1,
            2,
            NaraCollectionCoveragePlan(
                1,
                now.minusSeconds(1800),
                now,
                100,
                setOf(
                    NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT),
                ),
            ),
            now.plusSeconds(86400),
        )
    private val prepared = NaraRangeAttemptBinding(1, identity, 1, "dag", "key", now, NaraRangeAttemptStatus.PREPARED, null)
    private val claimed =
        prepared.copy(
            status = NaraRangeAttemptStatus.CLAIMED,
            leaseRenewal = NaraRangeLeaseRenewalState(now.plusSeconds(120), 0, null, null),
            claim =
                NaraRangeClaimBinding(UUID.randomUUID(), 1, 3, now, now.plusSeconds(120), now.plusSeconds(1800), emptyMap()),
        )

    @Test fun `prepared is not a processing claim even after queue time`() {
        assertThat(NaraRangeAttemptBindingPolicy.validity(prepared, now.plusSeconds(864000)))
            .isEqualTo(NaraRangeClaimValidity.NOT_CLAIMED)
    }

    @Test fun `lease boundary expires and processing deadline takes precedence without mutating binding`() {
        assertThat(NaraRangeAttemptBindingPolicy.validity(claimed, now.plusSeconds(119))).isEqualTo(NaraRangeClaimValidity.VALID)
        assertThat(NaraRangeAttemptBindingPolicy.validity(claimed, now.plusSeconds(120))).isEqualTo(NaraRangeClaimValidity.LEASE_EXPIRED)
        assertThat(NaraRangeAttemptBindingPolicy.validity(claimed, now.plusSeconds(1800)))
            .isEqualTo(NaraRangeClaimValidity.PROCESSING_DEADLINE_EXCEEDED)
        assertThat(claimed.claim!!.leaseExpiresAt).isEqualTo(now.plusSeconds(120))
    }

    @Test fun `default off settings admit only bounded lease within processing deadline`() {
        assertThat(NaraRangeCollectionProperties().enabled).isFalse()
        for ((processing, lease) in listOf(60 to 30, 60 to 60, 86400 to 900)) {
            assertThat(
                NaraRangeCollectionProperties(processingTimeoutSeconds = processing, leaseSeconds = lease).leaseSeconds,
            ).isEqualTo(lease)
        }
        for ((processing, lease) in listOf(59 to 30, 86401 to 30, 1800 to 29, 1800 to 901, 60 to 61)) {
            assertThrows<IllegalArgumentException> {
                NaraRangeCollectionProperties(processingTimeoutSeconds = processing, leaseSeconds = lease)
            }
        }
    }
}
