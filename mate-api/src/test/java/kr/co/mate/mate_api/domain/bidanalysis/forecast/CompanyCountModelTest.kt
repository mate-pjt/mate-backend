package kr.co.mate.mate_api.domain.bidanalysis.forecast

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bidanalysis.forecast.ForecastSample.CASE
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test

class CompanyCountModelTest {
    private val crowded = CASE.copy(industries = "0003")

    @Test
    fun `업종이 같은 지난 개찰만큼 참여할 것으로 본다`() {
        val model = requireNotNull(historyOf(count = 800).toModel())

        assertThat(requireNotNull(model.predict(CASE)).companyCount()).isBetween(8, 12)
        assertThat(requireNotNull(model.predict(crowded)).companyCount()).isBetween(80, 120)
        val prediction = requireNotNull(model.predict(crowded))
        assertThat(prediction.companyCount(-1.28)).isLessThan(prediction.companyCount())
        assertThat(prediction.companyCount(1.28)).isGreaterThan(prediction.companyCount())
    }

    @Test
    fun `같은 업무의 개찰이 없거나 모은 개찰이 모자라면 짐작하지 않는다`() {
        assertThat(requireNotNull(historyOf(count = 800).toModel()).predict(CASE.copy(bidType = BidType.GOODS))).isNull()
        // 최근 개찰과 그보다 앞선 개찰이 200건씩 있어야 한다.
        assertThat(historyOf(count = 400).toModel()).isNotNull()
        assertThat(historyOf(count = 399).toModel()).isNull()
        assertThat(CompanyCountModel.History().toModel()).isNull()
    }

    @Test
    fun `앞선 개찰과 업무가 같은 최근 개찰이 모자라면 더 모을 때까지 짐작하지 않는다`() {
        val goods = CASE.copy(bidType = BidType.GOODS)
        // 앞선 400건은 모두 공사이고, 맞혀 볼 최근 400건은 모두 물품이다.
        val history = historyOf(count = 400).apply { repeat(400) { add(goods, 20) } }
        assertThat(history.toModel()).isNull()

        repeat(400) { history.add(goods, 20) }

        assertThat(requireNotNull(requireNotNull(history.toModel()).predict(goods)).companyCount()).isBetween(16, 24)
    }

    @Test
    fun `모델을 만든 뒤에 모은 개찰도 다음 모델이 배운다`() {
        val history = historyOf(count = 400)
        val before = requireNotNull(requireNotNull(history.toModel()).predict(CASE)).companyCount()

        repeat(400) { history.add(CASE, 40) }

        assertThat(before).isBetween(8, 12)
        assertThat(requireNotNull(requireNotNull(history.toModel()).predict(CASE)).companyCount()).isGreaterThan(20)
    }

    @Test
    fun `참여 수가 구간마다 들 확률은 더해서 1이다`() {
        val starts = listOf(1, 5, 10, 20)
        val chances = CompanyCountPrediction(mean = 2.0, deviation = 0.5).chances(starts)

        assertThat(chances.sum()).isCloseTo(1.0, within(1e-12))
        // ln(4.5 + 1), ln(9.5 + 1), ln(19.5 + 1)에서 자른 정규분포(2, 0.5)의 넓이다.
        assertThat(chances[0]).isCloseTo(0.277426, within(1e-6))
        assertThat(chances[1]).isCloseTo(0.481468, within(1e-6))
        assertThat(chances[3]).isCloseTo(0.020633, within(1e-6))
    }

    @Test
    fun `입력과 정답의 관계를 무게의 크기와 함께 줄여 되찾는다`() {
        val answers = (1..200).map { doubleArrayOf(it / 10.0, 1.0, (it % 7).toDouble()) }.map { it to 2 * it[0] - 3 + 0.5 * it[2] }

        val weights = ridgeRegression(answers)

        // 무게의 크기를 함께 줄이므로 2, -3, 0.5보다 0 쪽으로 당겨진다. numpy로 따로 푼 답이다.
        assertThat(weights[0]).isCloseTo(1.979133, within(1e-6))
        assertThat(weights[1]).isCloseTo(-2.571999, within(1e-6))
        assertThat(weights[2]).isCloseTo(0.448501, within(1e-6))
    }

    /** 한 업종에는 10곳 안팎, 다른 업종에는 100곳 안팎이 참여한다. */
    private fun historyOf(count: Int) =
        CompanyCountModel.History().apply {
            for (index in 0 until count) if (index % 2 == 0) add(CASE, 8 + index % 5) else add(crowded, 80 + index % 41)
        }
}
