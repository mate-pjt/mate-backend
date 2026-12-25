package kr.co.mate.mate_api.domain.bidanalysis.forecast

import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceDistribution
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test

class ForecastRatesTest {
    private val distribution = PlannedPriceDistribution.of(3)

    @Test
    fun `바로 아래 업체는 떨어지고 이 사정률은 살아남는 예정가격이 뽑혀야 1순위다`() {
        val bidRates = doubleArrayOf(99.0, 100.0, 101.0)
        val someoneSurvives = distribution.probabilityAtMost(101.0)
        val betweenTwo = distribution.probabilityAtMost(99.5) - distribution.probabilityAtMost(99.0)

        assertThat(ForecastRates.firstPlaceChance(99.5, bidRates, distribution)).isCloseTo(betweenTwo / someoneSurvives, NEARLY)
        assertThat(ForecastRates.firstPlaceChance(98.5, bidRates, distribution))
            .isCloseTo(distribution.probabilityAtMost(98.5) / someoneSurvives, NEARLY)
        // 이미 있는 업체와 같은 자리에서는 먼저 낸 업체가 1순위인 것으로 본다.
        assertThat(ForecastRates.firstPlaceChance(100.0, bidRates, distribution)).isZero()
        assertThat(ForecastRates.firstPlaceChance(101.1, bidRates, distribution)).isZero()
    }

    @Test
    fun `모든 업체가 나올 수 없이 낮은 사정률을 냈으면 배울 것이 없다`() {
        val chances = ForecastRates.firstPlaceChances(doubleArrayOf(90.0, 95.0), PlannedPriceDistribution.of(2))

        assertThat(chances).hasSize(120).containsOnly(0.0)
    }

    @Test
    fun `칸마다의 확률은 이웃한 칸과 섞어 매끄럽게 만든다`() {
        // 혼자 아주 높게 낸 개찰에서는 이 사정률이 살아남기만 하면 1순위다.
        val chances = ForecastRates.firstPlaceChances(doubleArrayOf(103.0), distribution)

        assertThat(ForecastRates.centerOf(60)).isCloseTo(100.025, NEARLY)
        assertThat(chances[60]).isCloseTo(distribution.probabilityAtMost(100.025), within(0.01))
        // 100% 바로 아래에서 끊기는 확률도 이웃 칸으로 번진다.
        val cut = ForecastRates.firstPlaceChances(doubleArrayOf(100.0), distribution)
        assertThat(cut[59]).isBetween(0.4, 0.7)
        assertThat(cut[60]).isBetween(0.3, 0.5)
        assertThat(cut[70]).isZero()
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

    private companion object {
        private val NEARLY = within(1e-9)
    }
}
