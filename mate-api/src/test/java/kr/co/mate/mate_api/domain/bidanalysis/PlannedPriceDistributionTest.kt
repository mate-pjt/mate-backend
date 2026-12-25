package kr.co.mate.mate_api.domain.bidanalysis

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class PlannedPriceDistributionTest {
    @Test
    fun `예정가격이 정해질 확률은 1,365가지 추첨을 모두 더한 값과 같다`() {
        val expected =
            mapOf(
                2 to mapOf(99.3304 to 0.10, 99.6414 to 0.25, 100.0 to 0.50, 100.3586 to 0.75, 100.6696 to 0.90),
                3 to mapOf(98.8996 to 0.10, 99.3607 to 0.25, 99.8971 to 0.50, 100.4345 to 0.75, 100.9051 to 0.90),
            )

        expected.forEach { (range, quantiles) ->
            quantiles.forEach { (rate, probability) ->
                assertThat(PlannedPriceDistribution.of(range).probabilityAtMost(rate)).isCloseTo(probability, within(0.0001))
            }
        }
    }

    @Test
    fun `뽑은 네 칸이 가장 낮거나 높아도 나올 수 없는 비율은 확률이 0이나 1이다`() {
        val two = PlannedPriceDistribution.of(2)
        val three = PlannedPriceDistribution.of(3)

        val impossiblyLow = listOf(two.probabilityAtMost(90.0), two.probabilityAtMost(98.4), three.probabilityAtMost(97.5625))
        val impossiblyHigh = listOf(two.probabilityAtMost(101.6), two.probabilityAtMost(110.0), three.probabilityAtMost(102.3572))
        assertThat(impossiblyLow).allSatisfy { assertThat(it).isCloseTo(0.0, NEARLY) }
        assertThat(impossiblyHigh).allSatisfy { assertThat(it).isCloseTo(1.0, NEARLY) }
        assertThat(two.possibleRates.start).isCloseTo(98.4, NEARLY)
        assertThat(two.possibleRates.endInclusive).isCloseTo(101.6, NEARLY)
        assertThat(three.possibleRates.start).isCloseTo(97.5625, NEARLY)
        assertThat(three.possibleRates.endInclusive).isCloseTo(102.357143, within(1e-6))
        assertThat(two.probabilityAtMost(98.6)).isGreaterThan(0.0)
        assertThat(two.probabilityAtMost(101.4)).isLessThan(1.0)
    }

    @Test
    fun `나라장터가 쓰지 않는 범위는 받지 않는다`() {
        assertThrows<IllegalArgumentException> { PlannedPriceDistribution.of(1) }
    }

    private companion object {
        private val NEARLY = within(1e-9)
    }
}
