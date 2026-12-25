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
        // 모든 업체가 추천한 자리보다 낮게 내서 1순위가 될 수 없던 한 주다.
        val missed = openingTimes(week = 4).flatMap { List(PER_TIME) { _ -> it } }.map { trainer.learn(it, CASE, MISSED_RATES) }

        val nextWeek = requireNotNull(trainer.learn(monday(5), CASE, BID_RATES))

        val thisWeek = requireNotNull(missed.first())
        assertThat(nextWeek.recommendedRate).isEqualTo(thisWeek.recommendedRate)
        // 다섯 주 중 한 주가 빗나가 평균이 0.8배가 되고, 확률은 0까지 낮추지 않고 0.7배에서 멈춘다. 앞 주에는 조금 높여 둔 상태였다.
        assertThat(nextWeek.firstPlaceProbability / thisWeek.firstPlaceProbability).isBetween(0.52, 0.56)
    }

    @Test
    fun `개찰이 모자란 처음에는 예측하지 않는다`() {
        val trainer = RateForecastTrainer()

        assertThat(openingTimes(week = 0).mapNotNull { trainer.learn(it, CASE, BID_RATES) }).isEmpty()
        assertThat(trainer.learn(monday(1), CASE, BID_RATES)).isNull()
    }

    private fun trainerAfter(weeks: Int) =
        RateForecastTrainer().apply {
            (0 until weeks).flatMap { openingTimes(it) }.forEach { repeat(PER_TIME) { _ -> learn(it, CASE, BID_RATES) } }
        }

    private fun monday(week: Int): Instant = MONDAY + ForecastSample.week(week)

    private fun endOfLearning(lastWeek: Int): Instant = openingTimes(lastWeek).last().plusSeconds(1)

    private companion object {
        /** 같은 시각에 열린 개찰 수 */
        const val PER_TIME = 5
        private val MISSED_RATES = doubleArrayOf(98.0, 98.5, 99.0, 99.5, 100.0)
    }
}
