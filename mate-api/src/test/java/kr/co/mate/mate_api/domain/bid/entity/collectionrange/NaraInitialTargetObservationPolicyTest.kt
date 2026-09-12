package kr.co.mate.mate_api.domain.bid.entity.collectionrange

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraInitialTargetObservationPolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeInitialRequestKey
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraInitialTargetSelectionOrigin
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class NaraInitialTargetObservationPolicyTest {
    private val at = OffsetDateTime.parse("2026-09-01T10:00:00+09:00")

    @Test fun `initial forbids synthetic due timestamps on either side`() {
        assertThat(NaraInitialTargetObservationPolicy.matches(NaraInitialTargetSelectionOrigin.INITIAL, null, null)).isTrue()
        for ((stored, requested) in listOf(at to null, null to at, at to at)) {
            assertThat(NaraInitialTargetObservationPolicy.matches(NaraInitialTargetSelectionOrigin.INITIAL, stored, requested)).isFalse()
        }
    }

    @Test fun `recheck retains exact instant and required due timestamp`() {
        assertThat(
            NaraInitialTargetObservationPolicy.matches(
                NaraInitialTargetSelectionOrigin.RECHECK,
                at,
                OffsetDateTime.parse("2026-09-01T01:00:00Z"),
            ),
        ).isTrue()
        for ((stored, requested) in listOf(null to null, at to null, null to at, at to at.plusNanos(1))) {
            assertThat(NaraInitialTargetObservationPolicy.matches(NaraInitialTargetSelectionOrigin.RECHECK, stored, requested)).isFalse()
        }
    }

    @Test fun `initial canonical keys separate run notice and phase without fabricated time`() {
        val base = NaraRangeInitialRequestKey.baseAmount(1, 2, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)
        assertThat(base).isEqualTo("range-initial:1:BASE_AMOUNT:2")
        assertThat(
            setOf(
                base,
                NaraRangeInitialRequestKey.baseAmount(2, 2, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT),
                NaraRangeInitialRequestKey.baseAmount(1, 3, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT),
                NaraRangeInitialRequestKey.baseAmount(1, 2, BidNoticeBaseAmountCollectionTargetType.A_VALUE),
                NaraRangeInitialRequestKey.summary(1, 2),
            ),
        ).hasSize(5)
    }
}
