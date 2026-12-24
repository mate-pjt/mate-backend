package kr.co.mate.mate_api.domain.bidanalysis

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal

class ReservePriceDrawTest {
    @Test
    fun `서로 다른 네 개를 뽑는 1365개 조합의 평균을 낮은 가격부터 묶는다`() {
        val draw = ReservePriceDraw((1..15).map { BigDecimal(it * 1_000) })

        assertThat(draw.candidates.sumOf { it.combinationCount }).isEqualTo(1365)
        assertThat(draw.candidates.map { it.price }).isSorted().doesNotHaveDuplicates()
        // 가장 낮은 평균은 1~4번, 가장 높은 평균은 12~15번 한 가지로만 나온다.
        assertThat(draw.candidates.first()).isEqualTo(PlannedPriceCandidate(BigDecimal("2500.00"), 1))
        assertThat(draw.candidates.last()).isEqualTo(PlannedPriceCandidate(BigDecimal("13500.00"), 1))
    }

    @Test
    fun `평균은 나라장터처럼 소수 둘째 자리로 올린다`() {
        val draw = ReservePriceDraw(List(14) { BigDecimal("100.00") } + BigDecimal("100.01"))

        assertThat(draw.candidates)
            .containsExactly(PlannedPriceCandidate(BigDecimal("100.00"), 1001), PlannedPriceCandidate(BigDecimal("100.01"), 364))
    }

    @Test
    fun `실제 예정가격보다 낮은 조합과 같은 조합을 센다`() {
        val draw = ReservePriceDraw(List(14) { BigDecimal("100") } + BigDecimal("104"))

        assertThat(
            draw.positionOf(BigDecimal("101")),
        ).isEqualTo(PlannedPricePosition(lowerCombinationCount = 1001, sameCombinationCount = 364))
        // 공개된 예비가격이 반올림돼 0.01원 어긋나도 같은 가격으로 본다.
        assertThat(
            draw.positionOf(BigDecimal("100.01")),
        ).isEqualTo(PlannedPricePosition(lowerCombinationCount = 0, sameCombinationCount = 1001))
    }

    @Test
    fun `예비가격 수나 뽑은 수가 맞지 않으면 계산하지 않는다`() {
        assertThrows<IllegalArgumentException> { ReservePriceDraw(List(14) { BigDecimal.TEN }) }
        assertThrows<IllegalArgumentException> { ReservePriceDraw.plannedPriceOf(List(3) { BigDecimal.TEN }) }
    }
}
