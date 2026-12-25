package kr.co.mate.mate_api.domain.bidanalysis

import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceDraw.Companion.COMBINATION_COUNT
import java.math.BigDecimal
import java.math.RoundingMode

/** 한 개찰에서 탈락선을 정하는 값이다. 금액은 원 단위다. */
data class BidOpeningRule(
    /** 예비가격을 만든 기준 금액. 사정률은 이 금액 대비 비율(%)이다. */
    val baseAmount: BigDecimal,
    /** 예정가격에 곱하는 낙찰하한율(%). 예: 89.745 */
    val lowerLimitRate: BigDecimal,
    /** 하한율을 곱하지 않고 그대로 더하는 공사 보험료 등의 합계. A값 제도가 없는 개찰은 0이다. */
    val aValue: BigDecimal,
    /** 기초금액에 든 순공사원가(부가세 포함). 순공사원가 98% 규칙을 적용하지 않거나 알 수 없으면 null이다. */
    val pureConstructionCost: BigDecimal?,
) {
    init {
        require(baseAmount.signum() > 0) { "기초금액은 0보다 커야 합니다." }
        require(lowerLimitRate.signum() > 0) { "낙찰하한율은 0보다 커야 합니다." }
    }
}

/** 탈락선이 어떤 규칙으로 정해졌는지다. */
enum class BidMinimumAmountBasis {
    /** 낙찰하한가 */
    LOWER_LIMIT,

    /** 예정가격 순공사원가의 98%가 낙찰하한가보다 높은 경우 */
    PURE_CONSTRUCTION_COST,
}

/** 이 금액보다 낮게 투찰하면 탈락하는 선이다. 두 규칙의 금액 중 높은 쪽이 탈락선이 된다. */
data class BidMinimumAmount(
    /** 낙찰하한가를 0.01원 단위로 올린 금액. 이 금액과 같으면 탈락하지 않는다. */
    val lowerLimitAmount: BigDecimal,
    /** 예정가격 순공사원가의 98%. 순공사원가를 모르거나 이 규칙이 없는 개찰은 null이다. */
    val constructionCostAmount: BigDecimal?,
) {
    val amount: BigDecimal = maxOf(lowerLimitAmount, constructionCostAmount ?: lowerLimitAmount)

    val basis: BidMinimumAmountBasis =
        if (amount > lowerLimitAmount) BidMinimumAmountBasis.PURE_CONSTRUCTION_COST else BidMinimumAmountBasis.LOWER_LIMIT
}

/** 예정가격 후보 하나가 뽑혔을 때의 개찰 결과다. */
data class PlannedPriceOutcome(
    val candidate: PlannedPriceCandidate,
    val minimumAmount: BigDecimal,
    /** 1순위가 되는 투찰금액. 탈락선과 예정가격 사이에 아무도 없으면 null이다. */
    val firstPlaceAmount: BigDecimal?,
)

/** 어떤 투찰금액이 1순위가 되는 추첨 조합 수다. */
data class BidAmountOutcome(
    /** 1,365개 조합 중 이 금액이 1순위 자리에 서는 조합 수 */
    val combinationCount: Int,
    /** 이 금액을 낸 업체 수. 2 이상이면 나라장터가 추첨으로 한 곳을 고른다. */
    val sameAmountCompanyCount: Int,
) {
    /**
     * 한 업체가 1순위가 될 확률. 같은 금액을 낸 업체끼리는 조합 수를 똑같이 나눠 갖는다.
     *
     * 보여 주려고 반올림한 값이라 서로 다른 확률이 같아 보일 수 있다. 비교할 때는 [BY_FIRST_PLACE_PROBABILITY]를 쓴다.
     */
    val firstPlaceProbability: BigDecimal
        get() = multipleOfProbability(1, scale = 6)

    /**
     * 1순위 확률이 참여업체 평균(1 ÷ 업체 수)의 몇 배인지 구한다.
     *
     * @param companyCount 가격으로 겨룬 업체 수
     * @return 소수 둘째 자리까지 반올림한 배율
     */
    fun averageMultiple(companyCount: Int): BigDecimal = multipleOfProbability(companyCount, scale = 2)

    private fun multipleOfProbability(
        multiplier: Int,
        scale: Int,
    ): BigDecimal =
        (combinationCount.toLong() * multiplier)
            .toBigDecimal()
            .divide((COMBINATION_COUNT.toLong() * sameAmountCompanyCount).toBigDecimal(), scale, RoundingMode.HALF_UP)

    companion object {
        /** 1순위 확률이 낮은 금액부터 세운다. 나눗셈을 하지 않고 조합 수를 서로의 업체 수에 곱해 비교하므로 반올림 오차가 없다. */
        val BY_FIRST_PLACE_PROBABILITY: Comparator<BidAmountOutcome> =
            Comparator { left, right ->
                compareValues(
                    left.combinationCount.toLong() * right.sameAmountCompanyCount,
                    right.combinationCount.toLong() * left.sameAmountCompanyCount,
                )
            }
    }
}

/**
 * 예비가격을 뽑는 모든 조합마다 누가 1순위인지 세어, 투찰금액이 얼마나 유리했는지 계산한다.
 *
 * 탈락선 이상이면서 예정가격 이하인 가장 낮은 금액이 1순위다. 예비가격은 무작위로 뽑히므로 1순위가 되는 조합 수를
 * 1,365로 나눈 값이 그 금액의 1순위 확률이다.
 *
 * @param rule 기초금액, 낙찰하한율, A값, 순공사원가
 * @param draw 이 개찰의 예비가격 추첨
 * @param bidAmounts 가격으로 겨룬 업체들의 투찰금액. 같은 금액은 낸 업체 수만큼 반복한다.
 */
class BidOpeningCalculation(
    private val rule: BidOpeningRule,
    draw: ReservePriceDraw,
    bidAmounts: Collection<BigDecimal>,
) {
    private val companyCounts = bidAmounts.groupingBy { it.setScale(AMOUNT_SCALE) }.eachCount().toSortedMap()

    /** 낮은 예정가격부터 정렬한 후보별 결과 */
    val outcomes: List<PlannedPriceOutcome> =
        draw.candidates.map { candidate ->
            val minimum = minimumAmountOf(candidate.price).amount
            val lowestAlive = companyCounts.tailMap(minimum).let { if (it.isEmpty()) null else it.firstKey() }
            PlannedPriceOutcome(candidate, minimum, lowestAlive?.takeIf { it <= candidate.price })
        }

    private val combinationCounts =
        outcomes.groupingBy { it.firstPlaceAmount }.fold(0) { count, outcome -> count + outcome.candidate.combinationCount }

    /**
     * 실제로 참여한 업체의 투찰금액이 1순위가 되는 조합 수를 돌려준다.
     *
     * @param amount 생성할 때 넘긴 투찰금액 중 하나
     * @return 조합 수와 같은 금액을 낸 업체 수. 어떤 조합에서도 1순위가 아니면 조합 수가 0이다.
     * @throws IllegalArgumentException 참여한 금액이 아닌 경우
     */
    fun outcomeOf(amount: BigDecimal): BidAmountOutcome {
        val key = amount.setScale(AMOUNT_SCALE)
        return BidAmountOutcome(combinationCounts[key] ?: 0, requireNotNull(companyCounts[key]) { "이 개찰에 참여한 금액이 아닙니다." })
    }

    /**
     * 예정가격이 정해졌을 때의 탈락선을 구한다.
     *
     * 낙찰하한가는 반올림하면 실제 개찰과 어긋나므로 0.01원 단위로 올려 같은 결과가 나오게 한다.
     *
     * @param plannedPrice 뽑힌 네 예비가격의 평균(원)
     * @return 낙찰하한가와 예정가격 순공사원가의 98%
     */
    fun minimumAmountOf(plannedPrice: BigDecimal): BidMinimumAmount {
        val lowerLimit =
            (plannedPrice - rule.aValue)
                .multiply(rule.lowerLimitRate)
                .movePointLeft(PERCENT_DIGITS)
                .add(rule.aValue)
                .setScale(AMOUNT_SCALE, RoundingMode.CEILING)
        return BidMinimumAmount(lowerLimit, constructionCostAmountOf(plannedPrice))
    }

    /**
     * 투찰금액을 예정가격과 바로 비교할 수 있는 사정률로 바꾼다.
     *
     * 탈락선은 낙찰하한가와 순공사원가의 98% 중 높은 쪽이므로, 두 규칙으로 각각 되돌린 예정가격 중 낮은 쪽을 쓴다.
     *
     * @param amount 투찰금액(원)
     * @param plannedPrice 실제로 정해진 예정가격(원). 순공사원가 98% 규칙이 있는 개찰인지는 이 가격으로 정한다.
     * @return 탈락선이 투찰금액과 같아지는 예정가격은 기초금액의 몇 %인지. 실제 예정가격의 비율보다 낮으면 하한선 미달이다.
     */
    fun bidRateOf(
        amount: BigDecimal,
        plannedPrice: BigDecimal,
    ): BigDecimal {
        val atLowerLimit =
            (amount - rule.aValue).multiply(HUNDRED).divide(rule.lowerLimitRate, DIVISION_SCALE, RoundingMode.HALF_UP) + rule.aValue
        val atConstructionCost =
            constructionCostUnder(plannedPrice)?.let { cost ->
                largestCostWithin(amount).multiply(rule.baseAmount).divide(cost, DIVISION_SCALE, RoundingMode.HALF_UP)
            }
        return priceRateOf(minOf(atLowerLimit, atConstructionCost ?: atLowerLimit))
    }

    /**
     * 예정가격이나 예비가격이 기초금액의 몇 %인지 구한다.
     *
     * @param price 비교할 가격(원)
     * @return 소수 넷째 자리까지 반올림한 기초금액 대비 비율(%)
     */
    fun priceRateOf(price: BigDecimal): BigDecimal = averageRateOf(listOf(price))

    /**
     * 여러 가격의 평균이 기초금액의 몇 %인지 구한다. 평균을 먼저 반올림하면 기초금액이 작을 때 비율이 달라져 마지막에만 반올림한다.
     *
     * @param prices 평균을 낼 가격(원). 하나 이상이어야 한다.
     * @return 소수 넷째 자리까지 반올림한 기초금액 대비 비율(%)
     */
    fun averageRateOf(prices: List<BigDecimal>): BigDecimal =
        prices.sumOf { it }.multiply(HUNDRED).divide(rule.baseAmount * prices.size.toBigDecimal(), RATE_SCALE, RoundingMode.HALF_UP)

    /** 공식 기준대로 예정가격에 든 순공사원가와 그 98%를 각각 원 단위로 올린다. */
    private fun constructionCostAmountOf(plannedPrice: BigDecimal): BigDecimal? =
        constructionCostUnder(plannedPrice)?.let { cost ->
            cost
                .multiply(plannedPrice)
                .divide(rule.baseAmount, 0, RoundingMode.CEILING)
                .multiply(COST_FLOOR_RATE)
                .setScale(0, RoundingMode.CEILING)
                .setScale(AMOUNT_SCALE)
        }

    /** 98%를 원 단위로 올려도 투찰금액을 넘지 않는, 원 단위의 가장 큰 순공사원가다. [constructionCostAmountOf]의 올림을 되돌린다. */
    private fun largestCostWithin(amount: BigDecimal): BigDecimal =
        amount.setScale(0, RoundingMode.FLOOR).divide(COST_FLOOR_RATE, 0, RoundingMode.FLOOR)

    /** 순공사원가 98% 규칙은 예정가격 100억 원 미만 공사에만 있다. 규칙이 없으면 null이다. */
    private fun constructionCostUnder(plannedPrice: BigDecimal): BigDecimal? =
        rule.pureConstructionCost?.takeIf { it.signum() > 0 && plannedPrice < COST_RULE_LIMIT }

    private companion object {
        const val AMOUNT_SCALE = 2
        const val PERCENT_DIGITS = 2
        const val RATE_SCALE = 4
        const val DIVISION_SCALE = 10
        private val HUNDRED = BigDecimal(100)
        private val COST_FLOOR_RATE = BigDecimal("0.98")
        private val COST_RULE_LIMIT = BigDecimal("10000000000")
    }
}
