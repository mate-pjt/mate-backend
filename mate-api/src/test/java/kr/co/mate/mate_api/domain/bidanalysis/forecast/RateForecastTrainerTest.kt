package kr.co.mate.mate_api.domain.bidanalysis.forecast

import kr.co.mate.mate_api.domain.bidanalysis.forecast.ForecastSample.BID_RATES
import kr.co.mate.mate_api.domain.bidanalysis.forecast.ForecastSample.CASE
import kr.co.mate.mate_api.domain.bidanalysis.forecast.ForecastSample.MONDAY
import kr.co.mate.mate_api.domain.bidanalysis.forecast.ForecastSample.openingTimes
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test
import java.time.Instant

class RateForecastTrainerTest {
    @Test
    fun `업체가 비워 둔 자리 중 가장 유리한 사정률을 찾는다`() {
        val trainer = trainerAfter(weeks = 4)

        val forecast = requireNotNull(trainer.learn(monday(4), CASE, BID_RATES))

        // 99.7%와 101% 사이가 비어 있으므로 101%에 가까울수록 유리하다.
        assertThat(forecast.recommendedRate).isBetween(100.7, 101.0)
        assertThat(forecast.firstPlaceProbability).isEqualTo(forecast.firstPlaceChances.max())
        assertThat(forecast.averageProbability).isCloseTo(1.0 / 6, within(1e-9))
        assertThat(forecast.companyCount).isEqualTo(5)
        assertThat(forecast.similarOpeningCount).isEqualTo(4 * 42 * PER_TIME)
        assertThat(forecast.companyShares[40]).isCloseTo(0.2, within(1e-9))
        assertThat(forecast.learnedFrom).isEqualTo(MONDAY)
        assertThat(forecast.learnedUntil).isEqualTo(endOfLearning(lastWeek = 3))
        assertThat(trainer.learn(monday(4), CASE.copy(reservePriceRange = 2), BID_RATES)).isNull()
    }

    @Test
    fun `1순위 확률이 크게 낮지 않으면 하한선에 훨씬 덜 미달하는 사정률을 추천한다`() {
        val forecast = forecastAfter(crowdedBelow(100.7))

        // 확률은 99.225%가 가장 높지만 열에 여덟은 하한선에 미달한다. 확률이 그 80% 이상인 칸 중 미달이 가장 적은 칸이다. numpy로 따로 계산한 답이다.
        assertThat(mostLikelyRate(forecast)).isCloseTo(99.225, within(1e-9))
        assertThat(forecast.recommendedRate).isCloseTo(102.325, within(1e-9))
        assertThat(forecast.firstPlaceProbability).isEqualTo(forecast.firstPlaceChances[106])
        assertThat(forecast.firstPlaceProbability / forecast.firstPlaceChances.max()).isBetween(0.8, 0.85)
    }

    @Test
    fun `예정가격이 나올 수 없는 사정률은 미달하지 않더라도 추천하지 않는다`() {
        // 100.7% 위가 103%까지 비어 있어, 예정가격이 나올 수 없는 102.375% 위로도 1순위 확률이 80%를 넘는다.
        val forecast = forecastAfter(doubleArrayOf(99.4, 99.6, 99.8, 100.0, 100.2, 100.4, 100.7, 103.0))

        assertThat(mostLikelyRate(forecast)).isCloseTo(99.225, within(1e-9))
        assertThat(forecast.firstPlaceChances[107] / forecast.firstPlaceChances.max()).isGreaterThan(0.8)
        assertThat(forecast.recommendedRate).isCloseTo(102.325, within(1e-9))
    }

    @Test
    fun `덜 미달하는 사정률의 1순위 확률이 크게 낮으면 확률이 가장 높은 사정률을 추천한다`() {
        val forecast = forecastAfter(crowdedBelow(100.8))

        assertThat(forecast.recommendedRate).isEqualTo(mostLikelyRate(forecast)).isCloseTo(99.225, within(1e-9))
        assertThat(forecast.firstPlaceProbability).isEqualTo(forecast.firstPlaceChances.max())
    }

    @Test
    fun `지난 개찰의 예측에는 그 주의 결과가 섞이지 않는다`() {
        val (left, right) = List(2) { trainerAfter(weeks = 4) }
        val last = openingTimes(week = 4).last()

        openingTimes(week = 4).dropLast(1).forEach { repeat(PER_TIME) { _ -> left.learn(it, CASE, BID_RATES) } }
        openingTimes(week = 4).dropLast(1).forEach { repeat(PER_TIME) { _ -> right.learn(it, CASE, doubleArrayOf(98.0, 100.0)) } }

        val leftForecast = requireNotNull(left.learn(last, CASE, BID_RATES))
        val rightForecast = requireNotNull(right.learn(last, CASE, BID_RATES))
        assertThat(leftForecast.firstPlaceChances).containsExactly(*rightForecast.firstPlaceChances)
        assertThat(leftForecast.learnedUntil).isEqualTo(endOfLearning(lastWeek = 3))
        // 다음 주부터는 서로 다른 결과를 배운 것이 드러난다.
        val nextLeft = requireNotNull(left.learn(monday(5), CASE, BID_RATES))
        val nextRight = requireNotNull(right.learn(monday(5), CASE, BID_RATES))
        assertThat(nextLeft.companyShares[30]).isNotCloseTo(nextRight.companyShares[30], within(0.01))
    }

    @Test
    fun `한 주의 예측이 크게 빗나가면 다음 주부터 확률을 낮춘다`() {
        val trainer = trainerAfter(weeks = 4)
        // 추천한 자리에 업체가 몰려 1순위가 되기 어려웠던 한 주다.
        val missed = openingTimes(week = 4).flatMap { List(PER_TIME) { _ -> it } }.map { trainer.learn(it, CASE, MISSED_RATES) }

        val nextWeek = requireNotNull(trainer.learn(monday(5), CASE, BID_RATES))

        val thisWeek = requireNotNull(missed.first())
        assertThat(thisWeek.recommendedRate).isCloseTo(100.725, within(1e-9))
        // 다섯 주 중 한 주가 빗나가 평균이 0.81배가 되고, 1.05배로 높여 둔 확률은 0까지 낮추지 않고 0.7배에서 멈춘다. numpy로 따로 계산한 답이다.
        assertThat(nextWeek.firstPlaceProbability / thisWeek.firstPlaceProbability).isCloseTo(0.543981, within(1e-6))
    }

    @Test
    fun `지난 예측이 낮았던 만큼 높여도 확률은 1을 넘지 않고, 높이기 전에 가장 유리하던 사정률을 고른다`() {
        val trainer = RateForecastTrainer()
        val alone = CASE.copy(reservePriceRange = 2)
        // 업체가 고르게 내던 공고에서 어느 한 주만 다른 업체가 모두 떨어질 수밖에 없었다.
        for (week in 0..4) {
            val bidRates = if (week == 4) IMPOSSIBLE_RATES else MISSED_RATES
            for (openedAt in openingTimes(week)) {
                repeat(PER_TIME) { trainer.learn(openedAt, CASE, bidRates) }
                trainer.learn(openedAt, alone, IMPOSSIBLE_RATES)
            }
        }

        val forecast = requireNotNull(trainer.learn(monday(5), alone, IMPOSSIBLE_RATES))

        assertThat(forecast.firstPlaceProbability).isEqualTo(1.0)
        assertThat(forecast.firstPlaceChances.toList()).allMatch { it in 0.0..1.0 }
        // ±2%에서는 101.5%까지 올려야 언제나 하한선을 넘는다. 높인 확률은 100.3%에서 이미 1이 된다.
        assertThat(forecast.recommendedRate).isGreaterThan(101.4)
    }

    @Test
    fun `다른 업체가 모두 떨어질 수밖에 없던 개찰만 배워도 확률을 잃지 않는다`() {
        val trainer = trainerAfter(weeks = 4, bidRates = IMPOSSIBLE_RATES)

        val forecast = requireNotNull(trainer.learn(monday(4), CASE, IMPOSSIBLE_RATES))

        assertThat(forecast.firstPlaceProbability).isCloseTo(1.0, within(1e-6))
    }

    @Test
    fun `개찰이 모자란 처음에는 예측하지 않는다`() {
        val trainer = RateForecastTrainer()

        assertThat(openingTimes(week = 0).mapNotNull { trainer.learn(it, CASE, BID_RATES) }).isEmpty()
        assertThat(trainer.learn(monday(1), CASE, BID_RATES)).isNull()
    }

    @Test
    fun `배우기를 마치면 마지막 주의 개찰까지 배운 모델을 만들고, 마지막 개찰의 시각을 알려 준다`() {
        val trainer = trainerAfter(weeks = 5)
        // 개찰 결과는 몇 주씩 늦게 들어온다.
        val now = monday(8)

        val forecast = requireNotNull(trainer.finish(now)?.forecast(CASE))

        assertThat(forecast.learnedUntil).isEqualTo(endOfLearning(lastWeek = 4))
        assertThat(forecast.similarOpeningCount).isEqualTo(5 * 42 * PER_TIME)
        assertThat(RateForecastTrainer().finish(now)).isNull()
    }

    private fun trainerAfter(
        weeks: Int,
        bidRates: DoubleArray = BID_RATES,
    ) = RateForecastTrainer().apply {
        (0 until weeks).flatMap { openingTimes(it) }.forEach { repeat(PER_TIME) { _ -> learn(it, CASE, bidRates) } }
    }

    private fun forecastAfter(bidRates: DoubleArray): RateForecast =
        requireNotNull(trainerAfter(weeks = 4, bidRates).learn(monday(4), CASE, bidRates))

    private fun mostLikelyRate(forecast: RateForecast): Double =
        ForecastRates.centerOf(forecast.firstPlaceChances.indices.maxBy { forecast.firstPlaceChances[it] })

    /** 99.4%부터 [highest]까지 업체가 몰리고 102.5%까지 비어 있어, 99.4% 아래와 [highest] 위가 모두 유리한 개찰이다. */
    private fun crowdedBelow(highest: Double) = doubleArrayOf(99.4, 99.6, 99.8, 100.0, 100.2, 100.4, highest, 102.5)

    private fun monday(week: Int): Instant = MONDAY + ForecastSample.week(week)

    private fun endOfLearning(lastWeek: Int): Instant = openingTimes(lastWeek).last().plusSeconds(1)

    private companion object {
        /** 같은 시각에 열린 개찰 수 */
        const val PER_TIME = 5

        /** 추천하는 100.7% 언저리에 업체가 몰린 개찰 */
        private val MISSED_RATES = doubleArrayOf(99.7, 100.2, 100.5, 100.7, 100.8, 101.0, 101.3)

        /** 하한선을 넘을 수 없는 투찰뿐인 개찰 */
        private val IMPOSSIBLE_RATES = doubleArrayOf(90.0, 95.0)
    }
}
