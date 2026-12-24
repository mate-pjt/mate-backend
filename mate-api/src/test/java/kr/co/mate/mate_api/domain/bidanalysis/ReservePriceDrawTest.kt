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
    fun `공개된 예정가격과 같은 후보만 실제로 뽑힌 후보다`() {
        val prices = List(14) { BigDecimal("100.00") } + BigDecimal("100.01")

        fun actualCandidateAt(plannedPrice: String) =
            ReservePriceDraw(prices, AnnouncedDraw(BigDecimal(plannedPrice), drawnNumbers = emptySet())).actualCandidate

        assertThat(actualCandidateAt("100")).isEqualTo(PlannedPriceCandidate(BigDecimal("100.00"), 1001))
        assertThat(actualCandidateAt("100.01")).isEqualTo(PlannedPriceCandidate(BigDecimal("100.01"), 364))
        assertThat(actualCandidateAt("100.02")).isNull()
        assertThat(ReservePriceDraw(prices).actualCandidate).isNull()
    }

    @Test
    fun `뽑힌 네 번호의 평균이 0_01원 어긋나면 그 조합만 공개된 예정가격을 쓴다`() {
        val prices = List(14) { BigDecimal("100") } + BigDecimal("104")

        val draw = ReservePriceDraw(prices, AnnouncedDraw(BigDecimal("101.01"), drawnNumbers = setOf(12, 13, 14, 15)))

        // 1·2·3·15번을 뽑아도 평균은 똑같이 101원이지만, 실제로 뽑힌 번호가 아니라 그대로 둔다.
        val actual = PlannedPriceCandidate(BigDecimal("101.01"), 1)
        assertThat(draw.candidates)
            .containsExactly(PlannedPriceCandidate(BigDecimal("100.00"), 1001), PlannedPriceCandidate(BigDecimal("101.00"), 363), actual)
        assertThat(draw.actualCandidate).isEqualTo(actual)
        assertThat(draw.plannedPriceOf(setOf(15, 14, 13, 12))).isEqualTo(BigDecimal("101.01"))
        assertThat(draw.plannedPriceOf(setOf(1, 2, 3, 15))).isEqualTo(BigDecimal("101.00"))
    }

    @Test
    fun `더 크게 어긋나거나 뽑힌 네 번호를 모르면 후보를 그대로 둔다`() {
        val prices = List(14) { BigDecimal("100") } + BigDecimal("104")
        val tooFar = AnnouncedDraw(BigDecimal("101.02"), drawnNumbers = setOf(12, 13, 14, 15))
        val partlyKnown = AnnouncedDraw(BigDecimal("101.01"), drawnNumbers = setOf(14, 15))

        listOf(tooFar, partlyKnown).forEach { announced ->
            val draw = ReservePriceDraw(prices, announced)

            assertThat(draw.candidates.map { it.price }).containsExactly(BigDecimal("100.00"), BigDecimal("101.00"))
            assertThat(draw.actualCandidate).isNull()
        }
    }

    @Test
    fun `바꾼 가격이 다른 후보와 같아지면 한 후보로 묶는다`() {
        val prices = List(14) { BigDecimal("100.00") } + BigDecimal("100.01")

        val draw = ReservePriceDraw(prices, AnnouncedDraw(BigDecimal("100.01"), drawnNumbers = setOf(1, 2, 3, 4)))

        assertThat(draw.candidates)
            .containsExactly(PlannedPriceCandidate(BigDecimal("100.00"), 1000), PlannedPriceCandidate(BigDecimal("100.01"), 365))
        assertThat(draw.actualCandidate).isEqualTo(draw.candidates.last())
    }

    @Test
    fun `예비가격 수나 뽑은 번호가 맞지 않으면 계산하지 않는다`() {
        val draw = ReservePriceDraw(List(15) { BigDecimal.TEN })

        assertThrows<IllegalArgumentException> { ReservePriceDraw(List(14) { BigDecimal.TEN }) }
        assertThrows<IllegalArgumentException> { draw.plannedPriceOf(setOf(1, 2, 3)) }
        assertThrows<IllegalArgumentException> { draw.plannedPriceOf(setOf(1, 2, 3, 16)) }
    }
}
