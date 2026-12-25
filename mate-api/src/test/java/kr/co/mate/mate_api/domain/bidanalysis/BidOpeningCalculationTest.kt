package kr.co.mate.mate_api.domain.bidanalysis

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal

class BidOpeningCalculationTest {
    /** 예정가격이 1억 원(1,001가지) 또는 1억 100만 원(364가지)이 되는 추첨 */
    private val draw = ReservePriceDraw(List(14) { BigDecimal("100000000") } + BigDecimal("104000000"))
    private val rule = BidOpeningRule(BigDecimal("100000000"), BigDecimal("90"), BigDecimal.ZERO, null)

    @Test
    fun `조합마다 탈락선 이상인 가장 낮은 금액을 1순위로 센다`() {
        val calculation = calculate("89999999", "90000000", "90899999.99", "90900000", "95000000")

        assertThat(calculation.combinationsOf("89999999")).isZero()
        assertThat(calculation.combinationsOf("90000000")).isEqualTo(1001)
        assertThat(calculation.combinationsOf("90899999.99")).isZero()
        assertThat(calculation.combinationsOf("90900000")).isEqualTo(364)
        assertThat(calculation.combinationsOf("95000000")).isZero()
    }

    @Test
    fun `예정가격보다 높은 금액은 1순위가 되지 않고 아무도 없으면 1순위가 비어 있다`() {
        val calculation = calculate("80000000", "100500000")

        assertThat(calculation.outcomes.map { it.firstPlaceAmount }).containsExactly(null, BigDecimal("100500000.00"))
        assertThat(calculation.combinationsOf("100500000")).isEqualTo(364)
    }

    @Test
    fun `같은 금액을 낸 업체는 조합을 나눠 갖는다`() {
        val outcome = calculate("90000000", "90000000", "90900000").outcomeOf(BigDecimal("90000000"))

        assertThat(outcome).isEqualTo(BidAmountOutcome(combinationCount = 1001, sameAmountCompanyCount = 2))
        assertThat(outcome.firstPlaceProbability).isEqualByComparingTo("0.366667")
    }

    @Test
    fun `평균 대비 배율은 반올림한 확률이 아니라 조합 수로 바로 구한다`() {
        // 11,609 ÷ 1,365 = 8.5047…이다. 반올림한 확률 0.000733에 곱하면 8.51이 된다.
        assertThat(BidAmountOutcome(combinationCount = 1, sameAmountCompanyCount = 1).averageMultiple(companyCount = 11_609))
            .isEqualTo(BigDecimal("8.50"))
    }

    @Test
    fun `참여하지 않은 금액의 조합 수는 묻지 못한다`() {
        assertThrows<IllegalArgumentException> { calculate("90000000").outcomeOf(BigDecimal("90000001")) }
    }

    @Test
    fun `탈락선을 원 단위로 반올림하지 않아 1원 차이로 갈리는 업체를 가린다`() {
        val rule = BidOpeningRule(BigDecimal("100000000"), BigDecimal("87.745"), BigDecimal.ZERO, null)
        val draw = ReservePriceDraw(List(15) { BigDecimal("100000001") })
        val calculation = BidOpeningCalculation(rule, draw, listOf(BigDecimal("87745000"), BigDecimal("87745001")))

        // 100,000,001 × 87.745% = 87,745,000.87745
        assertThat(calculation.minimumAmountOf(BigDecimal("100000001")).amount).isEqualTo(BigDecimal("87745000.88"))
        assertThat(calculation.combinationsOf("87745000")).isZero()
        assertThat(calculation.combinationsOf("87745001")).isEqualTo(1365)
    }

    @Test
    fun `A값은 하한율을 곱하지 않고 더하며 사정률도 같은 식을 되돌려 구한다`() {
        val calculation = BidOpeningCalculation(rule.copy(aValue = BigDecimal("10000000")), draw, listOf(BigDecimal("91000000")))

        // (1억 − 1천만) × 90% + 1천만
        assertThat(calculation.minimumAmountOf(BigDecimal("100000000"))).isEqualTo(BidMinimumAmount(BigDecimal("91000000.00"), null))
        assertThat(calculation.bidRateOf(BigDecimal("91000000"), PLANNED_PRICE)).isEqualTo(BigDecimal("100.0000"))
        assertThat(calculation.bidRateOf(BigDecimal("90100000"), PLANNED_PRICE)).isEqualTo(BigDecimal("99.0000"))
    }

    @ParameterizedTest(name = "기초금액 {0}, 순공사원가 {1}, 예정가격 {2} → {3}")
    @CsvSource(
        // 예정가격 순공사원가 95,000,002(올림)의 98%는 93,100,001.96이라 한 번 더 올린다.
        "99999999, 95000000, 100000001, 93100002.00, PURE_CONSTRUCTION_COST",
        // 순공사원가가 낮으면 낙찰하한가가 탈락선이다.
        "100000000, 80000000, 100000000, 90000000.00, LOWER_LIMIT",
        // 예정가격 100억 원부터는 순공사원가 규칙이 없다.
        "10000000000, 9500000000, 10000000000, 9000000000.00, LOWER_LIMIT",
    )
    fun `순공사원가의 98퍼센트가 낙찰하한가보다 높으면 그 금액이 탈락선이고 탈락선의 사정률은 예정가격과 같다`(
        baseAmount: BigDecimal,
        cost: BigDecimal,
        plannedPrice: BigDecimal,
        expectedAmount: BigDecimal,
        expectedBasis: BidMinimumAmountBasis,
    ) {
        val calculation = BidOpeningCalculation(BidOpeningRule(baseAmount, BigDecimal("90"), BigDecimal.ZERO, cost), draw, emptyList())

        val minimum = calculation.minimumAmountOf(plannedPrice)

        assertThat(minimum.amount).isEqualTo(expectedAmount)
        assertThat(minimum.basis).isEqualTo(expectedBasis)
        assertThat(calculation.bidRateOf(minimum.amount, plannedPrice)).isEqualTo(calculation.priceRateOf(plannedPrice))
    }

    @Test
    fun `탈락선에 1원 모자란 투찰의 사정률은 예정가격보다 높지 않다`() {
        val rule = BidOpeningRule(BigDecimal("11000000"), BigDecimal("90"), BigDecimal.ZERO, BigDecimal("10450000"))
        val calculation = BidOpeningCalculation(rule, draw, emptyList())
        val plannedPrice = BigDecimal("10999994")

        // 예정가격 순공사원가 10,449,995원(올림)의 98%는 10,240,995.1원이라 한 번 더 올린다.
        assertThat(calculation.minimumAmountOf(plannedPrice).amount).isEqualByComparingTo("10240996")
        assertThat(calculation.priceRateOf(plannedPrice)).isEqualTo(BigDecimal("99.9999"))
        // 올림을 되돌리지 않고 98%로만 나누면 100.0000%가 되어 살아남은 것처럼 보인다.
        assertThat(calculation.bidRateOf(BigDecimal("10240995"), plannedPrice)).isEqualTo(BigDecimal("99.9999"))
        assertThat(calculation.bidRateOf(BigDecimal("10240996"), plannedPrice)).isEqualTo(BigDecimal("100.0000"))
    }

    @Test
    fun `순공사원가 규칙이 있는 개찰인지는 실제 예정가격이 100억 원 미만인지로 정한다`() {
        val rule = BidOpeningRule(BigDecimal("10000000000"), BigDecimal("90"), BigDecimal.ZERO, BigDecimal("9500000000"))
        val calculation = BidOpeningCalculation(rule, draw, emptyList())
        val amount = BigDecimal("9050000000")

        // 예정가격이 99.9%면 순공사원가의 98%인 93억 69만 원에 못 미쳐 탈락한다: 9,050,000,000 ÷ 9,310,000,000
        assertThat(calculation.bidRateOf(amount, BigDecimal("9990000000"))).isEqualTo(BigDecimal("97.2073"))
        // 100억 원부터는 낙찰하한가만 넘으면 된다: 9,050,000,000 ÷ 90% ÷ 10,000,000,000
        assertThat(calculation.bidRateOf(amount, BigDecimal("10000000000"))).isEqualTo(BigDecimal("100.5556"))
    }

    @Test
    fun `입찰 실무 교육 자료에 실린 실제 개찰과 하한가, 순공사원가의 98퍼센트, 사정률이 같다`() {
        // 공고 R26BK01257194-000. 교육 자료는 낙찰하한가를 원 단위로 올려 591,302,772원으로 적었다.
        val rule = BidOpeningRule(BigDecimal("656260000"), BigDecimal("89.745"), BigDecimal("42208397"), BigDecimal("548051654"))
        val calculation = BidOpeningCalculation(rule, draw, emptyList())

        assertThat(calculation.minimumAmountOf(BigDecimal("654046800")))
            .isEqualTo(BidMinimumAmount(BigDecimal("591302771.78"), BigDecimal("535279314.00")))
        assertThat(calculation.priceRateOf(BigDecimal("654046800"))).isEqualTo(BigDecimal("99.6628"))
        assertThat(calculation.bidRateOf(BigDecimal("591315402"), BigDecimal("654046800"))).isEqualTo(BigDecimal("99.6649"))
    }

    private fun calculate(vararg amounts: String) = BidOpeningCalculation(rule, draw, amounts.map(::BigDecimal))

    private fun BidOpeningCalculation.combinationsOf(amount: String) = outcomeOf(BigDecimal(amount)).combinationCount

    private companion object {
        val PLANNED_PRICE = BigDecimal("100000000")
    }
}
