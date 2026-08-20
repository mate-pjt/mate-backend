package kr.co.mate.mate_api.domain.company.enums

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PreferredBidNoticeAmountRangeTest {
    @Test
    fun `특정 구간은 승인된 최소 포함 최대 미포함 경계를 소유한다`() {
        assertThat(specificRanges().map { it.minimumInclusive to it.maximumExclusive })
            .containsExactly(
                null to 100_000_000L,
                100_000_000L to 500_000_000L,
                500_000_000L to 1_000_000_000L,
                1_000_000_000L to 5_000_000_000L,
                5_000_000_000L to null,
            )
    }

    @Test
    fun `특정 구간 경계는 서로 겹치지 않고 빈틈없이 이어진다`() {
        specificRanges().zipWithNext().forEach { (current, next) ->
            assertThat(current.maximumExclusive).isEqualTo(next.minimumInclusive)
        }
    }

    @Test
    fun `ANY만 금액 경계를 두지 않아 미설정 NULL과 구분되는 명시적 값이다`() {
        assertThat(PreferredBidNoticeAmountRange.entries.filter { it.minimumInclusive == null && it.maximumExclusive == null })
            .containsExactly(PreferredBidNoticeAmountRange.ANY)
    }

    private fun specificRanges(): List<PreferredBidNoticeAmountRange> =
        PreferredBidNoticeAmountRange.entries.filterNot { it == PreferredBidNoticeAmountRange.ANY }
}
