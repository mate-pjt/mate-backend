package kr.co.mate.mate_api.domain.bidanalysis

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class PlannedPriceTendencyTest {
    /** 20건이면 평균이 0.5에서 2.576 ÷ √240 = 0.1663보다 멀리 벗어나야 치우친 것으로 본다. */
    @ParameterizedTest(name = "20건의 평균 자리 {0} → {1}")
    @CsvSource("0.50, AS_EXPECTED", "0.66, AS_EXPECTED", "0.67, UNUSUAL", "0.34, AS_EXPECTED", "0.33, UNUSUAL")
    fun `추첨만으로 백 번에 한 번 나올 만큼 벗어나야 치우쳤다고 본다`(
        average: Double,
        expected: PlannedPriceTendency,
    ) {
        assertThat(PlannedPriceTendency.of(List(20) { average })).isEqualTo(expected)
    }

    @Test
    fun `개찰이 많을수록 작은 치우침도 알아본다`() {
        assertThat(PlannedPriceTendency.of(List(200) { 0.56 })).isEqualTo(PlannedPriceTendency.UNUSUAL)
        assertThat(PlannedPriceTendency.of(List(100) { 0.56 })).isEqualTo(PlannedPriceTendency.AS_EXPECTED)
    }

    @Test
    fun `개찰이 20건보다 적으면 판단하지 않는다`() {
        assertThat(PlannedPriceTendency.of(List(19) { 0.99 })).isEqualTo(PlannedPriceTendency.TOO_FEW)
        assertThat(PlannedPriceTendency.of(emptyList())).isEqualTo(PlannedPriceTendency.TOO_FEW)
    }
}
