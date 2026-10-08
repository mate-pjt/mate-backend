package kr.co.mate.mate_api.domain.industry

import kr.co.mate.mate_api.domain.industry.IndustryInclusionRelationObservationPolicy.Decision
import kr.co.mate.mate_api.domain.industry.IndustryInclusionRelationObservationPolicy.Observation
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class IndustryInclusionRelationObservationPolicyTest {
    private val at = OffsetDateTime.parse("2026-01-01T00:00:00Z")

    @Test
    fun newerCollectionWinsEvenWithLowerPayloadId() {
        val active = Observation(99, at, "X")
        assertThat(IndustryInclusionRelationObservationPolicy.decide(Observation(1, at.plusDays(1), "X"), active, listOf(active)))
            .isEqualTo(Decision.REPLACE_ACTIVE)
        assertThat(IndustryInclusionRelationObservationPolicy.decide(Observation(100, at.minusDays(1), "Y"), active, listOf(active)))
            .isEqualTo(Decision.INSERT_INACTIVE)
    }

    @Test
    fun sameInstantUsesIdOnlyWhenMeaningAgrees() {
        val active = Observation(2, at, "X")
        assertThat(IndustryInclusionRelationObservationPolicy.decide(Observation(3, at, "X"), active, listOf(active)))
            .isEqualTo(Decision.REPLACE_ACTIVE)
        assertThat(IndustryInclusionRelationObservationPolicy.decide(Observation(1, at, "X"), active, listOf(active)))
            .isEqualTo(Decision.INSERT_INACTIVE)
        assertThatThrownBy { IndustryInclusionRelationObservationPolicy.decide(Observation(3, at, "Y"), active, listOf(active)) }
            .isInstanceOf(MateException::class.java)
    }

    @Test
    fun unseenPairIsAcceptedButDeletedOnlyPairNeverRestores() {
        val previous = Observation(1, at, "X")
        assertThat(IndustryInclusionRelationObservationPolicy.decide(previous, null, emptyList())).isEqualTo(Decision.INSERT_ACTIVE)
        listOf(at.minusDays(1), at.plusDays(1)).forEach { fetchedAt ->
            assertThatThrownBy { IndustryInclusionRelationObservationPolicy.decide(Observation(2, fetchedAt, "X"), null, listOf(previous)) }
                .isInstanceOf(MateException::class.java)
        }
    }
}
