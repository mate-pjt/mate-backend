package kr.co.mate.mate_api.domain.bid.entity.collectioncoverage

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageIntervals
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageQueryStatus
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageTimePolicy
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageWindowPolicy
import kr.co.mate.mate_api.global.config.properties.NaraCollectionCoverageProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant

class NaraCoverageIntervalsTest {
    private val start = Instant.parse("2026-09-08T15:00:00Z")

    private fun span(
        from: Long,
        to: Long,
    ) = NaraCoverageInterval(start.plusSeconds(from * 60), start.plusSeconds(to * 60))

    @Test fun `union removes overlap and joins touching ranges without filling gaps`() {
        assertThat(NaraCoverageIntervals.union(listOf(span(20, 30), span(0, 10), span(5, 15), span(15, 20), span(40, 45))))
            .containsExactly(span(0, 30), span(40, 45))
    }

    @Test fun `touching endpoints have no intersection`() {
        assertThat(NaraCoverageIntervals.intersect(span(0, 15), span(15, 30))).isNull()
        assertThat(NaraCoverageIntervals.intersection(listOf(span(0, 20), span(25, 30)), listOf(span(15, 28))))
            .containsExactly(span(15, 20), span(25, 28))
    }

    @Test fun `subtraction handles overlaps holes and exclusions spanning multiple bases`() {
        assertThat(NaraCoverageIntervals.subtract(listOf(span(0, 10), span(20, 30), span(40, 60)), listOf(span(5, 45), span(50, 55))))
            .containsExactly(span(0, 5), span(45, 50), span(55, 60))
    }

    @Test fun `partial quarter hour scope is not expanded to whole slot`() {
        val result =
            NaraCoverageWindowPolicy.assess(
                span(0, 30),
                listOf(span(15, 60)),
                null,
                NaraCoverageTimePolicy.boundaries(start.plusSeconds(7200), null),
                listOf(span(10, 20), span(18, 25)),
            )
        assertThat(result.managed).containsExactly(span(15, 30))
        assertThat(result.eligible).containsExactly(span(15, 30))
        assertThat(result.covered).containsExactly(span(15, 25))
        assertThat(result.missing).containsExactly(span(25, 30))
    }

    @Test fun `fractional current minute is waiting and never a subsecond missing interval`() {
        val boundaries = NaraCoverageTimePolicy.boundaries(start.plusNanos(500_000_000), null)
        val result = NaraCoverageWindowPolicy.assess(span(0, 30), listOf(span(0, 30)), null, boundaries, emptyList())
        assertThat(result.eligible).isEmpty()
        assertThat(result.grace).containsExactly(span(0, 1))
        assertThat(result.future).containsExactly(span(1, 30))
        assertThat(result.missing).isEmpty()
    }

    @Test fun `exact minute has no current-minute grace while nonaligned grace rounds conservatively`() {
        val exact = NaraCoverageTimePolicy.boundaries(start, null)
        assertThat(exact.eligibleCutoff).isEqualTo(start)
        assertThat(exact.futureStart).isEqualTo(start)
        val boundaries = NaraCoverageTimePolicy.boundaries(start.plusSeconds(90).plusNanos(500_000_000), 30)
        val result = NaraCoverageWindowPolicy.assess(span(0, 30), listOf(span(0, 30)), null, boundaries, listOf(span(0, 30)))
        assertThat(result.eligible).containsExactly(span(0, 1))
        assertThat(result.covered).containsExactly(span(0, 1))
        assertThat(result.grace).containsExactly(span(1, 2))
        assertThat(result.future).containsExactly(span(2, 30))
        assertThat((result.eligible + result.grace + result.future).sumOf { it.durationSeconds }).isEqualTo(1800)
    }

    @Test fun `unmanaged proof cannot expand scope and status distinguishes not applicable from missing`() {
        val result =
            NaraCoverageWindowPolicy.assess(
                span(0, 30),
                emptyList(),
                null,
                NaraCoverageTimePolicy.boundaries(start.plusSeconds(7200), null),
                listOf(span(0, 30)),
            )
        assertThat(result.managed).isEmpty()
        assertThat(result.covered).isEmpty()
        assertThat(NaraCoverageIntervals.status(0, 0)).isEqualTo(NaraCoverageQueryStatus.NOT_APPLICABLE)
        assertThat(NaraCoverageIntervals.status(1800, 0)).isEqualTo(NaraCoverageQueryStatus.MISSING)
        assertThat(NaraCoverageIntervals.status(1800, 900)).isEqualTo(NaraCoverageQueryStatus.PARTIAL)
        assertThat(NaraCoverageIntervals.status(1800, 1800)).isEqualTo(NaraCoverageQueryStatus.VERIFIED)
    }

    @Test fun `operational start rejects fractional and non-minute settings`() {
        assertThrows<IllegalArgumentException> { NaraCollectionCoverageProperties(start.plusSeconds(1)) }
        assertThrows<IllegalArgumentException> { NaraCollectionCoverageProperties(start.plusNanos(1)) }
        assertThat(NaraCollectionCoverageProperties(start).operationalStart).isEqualTo(start)
    }
}
