package kr.co.mate.mate_api.domain.bidanalysis.forecast

import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceDistribution
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test

class ForecastRatesTest {
    private val distribution = PlannedPriceDistribution.of(3)

    @Test
    fun `바로 아래 업체는 떨어지고 이 사정률은 살아남는 예정가격이 뽑혀야 1순위다`() {
        val bidRates = doubleArrayOf(99.0, 100.0, 100.0, 101.0)

        assertThat(chanceAt(98.5, bidRates)).isCloseTo(POINTS.map { atMost(98.5 + it) }.average(), NEARLY)
        assertThat(chanceAt(99.5, bidRates)).isCloseTo(POINTS.map { atMost(99.5 + it) }.average() - atMost(99.0), NEARLY)
        // 다른 업체가 모두 떨어지고 혼자 남는 추첨도 1순위다.
        assertThat(chanceAt(101.5, bidRates)).isCloseTo(POINTS.map { atMost(101.5 + it) }.average() - atMost(101.0), NEARLY).isPositive()
    }

    @Test
    fun `다른 업체가 투찰한 칸에서는 그 업체보다 낮은 자리와 높은 자리를 나눠 센다`() {
        val chance = chanceAt(100.0, doubleArrayOf(99.0, 100.0, 100.0, 101.0))

        // 100%보다 낮은 세 자리는 99% 업체만 떨어지면 되고, 높은 두 자리는 100% 업체들까지 떨어져야 한다.
        val lower = POINTS.take(3).sumOf { atMost(100.0 + it) - atMost(99.0) }
        val higher = POINTS.drop(3).sumOf { atMost(100.0 + it) - atMost(100.0) }
        assertThat(chance).isCloseTo((lower + higher) / 5, NEARLY)
        // numpy로 따로 계산한 답이다.
        assertThat(chance).isCloseTo(0.254638, within(1e-6))
    }

    @Test
    fun `다른 업체가 모두 떨어질 수밖에 없으면 하한선만 넘겨도 1순위다`() {
        val chances = ForecastRates.firstPlaceChances(doubleArrayOf(90.0, 95.0), distribution)

        assertThat(chances).hasSize(120)
        assertThat(chances[60]).isCloseTo(atMost(100.025), within(0.01))
        assertThat(chances.last()).isCloseTo(1.0, NEARLY)
    }

    @Test
    fun `칸마다의 확률은 이웃한 칸과 섞어 매끄럽게 만든다`() {
        // 혼자 아주 높게 낸 개찰에서는 이 사정률이 살아남기만 하면 1순위다.
        val chances = ForecastRates.firstPlaceChances(doubleArrayOf(103.0), distribution)

        assertThat(ForecastRates.centerOf(60)).isCloseTo(100.025, NEARLY)
        assertThat(chances[60]).isCloseTo(distribution.probabilityAtMost(100.025), within(0.01))
        // 100% 바로 위에서 0에 가깝게 떨어지는 확률도 이웃 칸으로 번진다. 섞는 식을 numpy로 따로 계산한 답이다.
        val cut = ForecastRates.firstPlaceChances(doubleArrayOf(100.0), distribution)
        assertThat(cut[59]).isCloseTo(0.2987, within(1e-4))
        assertThat(cut[60]).isCloseTo(0.2497, within(1e-4))
        assertThat(cut[70]).isCloseTo(0.2294, within(1e-4))
    }

    @Test
    fun `업체 비율은 구간마다 세고 범위를 벗어난 업체는 끝 구간에 넣는다`() {
        val shares = ForecastRates.companyShares(doubleArrayOf(90.0, 97.05, 100.0, 100.0999, 110.0))

        assertThat(shares).hasSize(60)
        assertThat(shares[0]).isCloseTo(0.4, NEARLY)
        assertThat(shares[30]).isCloseTo(0.4, NEARLY)
        assertThat(shares[59]).isCloseTo(0.2, NEARLY)
        assertThat(shares.sum()).isCloseTo(1.0, NEARLY)
    }

    private fun chanceAt(
        rate: Double,
        bidRates: DoubleArray,
    ) = ForecastRates.firstPlaceChance(rate, bidRates, distribution)

    private fun atMost(rate: Double) = distribution.probabilityAtMost(rate)

    private companion object {
        private val NEARLY = within(1e-9)

        /** 칸 하나를 평균하는 다섯 자리 */
        private val POINTS = listOf(-0.02125, -0.01125, -0.00125, 0.00875, 0.01875)
    }
}
