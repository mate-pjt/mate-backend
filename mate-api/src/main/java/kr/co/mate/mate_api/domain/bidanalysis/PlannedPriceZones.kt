package kr.co.mate.mate_api.domain.bidanalysis

import java.math.BigDecimal
import java.math.RoundingMode

/** 기초금액 대비 비율을 0.1%p씩 나눈 구간이다. 업체나 개찰이 몰린 곳을 추첨 확률과 견줄 때 쓴다. */
object PlannedPriceZones {
    private const val SCALE = 1

    /** 범위의 끝에 맞닿기만 한 구간이 부동소수점 오차로 들어가지 않게 하는 여유(%p) */
    private const val TOUCHING = 1e-9

    /** 구간이 시작하는 비율(%). ±3%까지의 예정가격이 모두 들어가는 97.0%부터 102.9%까지다. */
    val STARTS: List<BigDecimal> = (970L..1029L).map { BigDecimal.valueOf(it, SCALE) }

    /** 구간의 폭(%p) */
    val WIDTH: BigDecimal = BigDecimal.valueOf(1, SCALE)

    /**
     * 비율이 드는 구간을 찾는다.
     *
     * @param rate 기초금액 대비 비율(%)
     * @return 그 구간이 시작하는 비율
     */
    fun startOf(rate: BigDecimal): BigDecimal = rate.setScale(SCALE, RoundingMode.FLOOR)

    /**
     * 예정가격이 나올 수 있는 구간을 찾는다. 양 끝에는 확률이 백만분의 일보다 작은 구간도 있다.
     *
     * @param reservePriceRange 예비가격 범위(±2%면 2, ±3%면 3)
     * @return 구간이 시작하는 비율. 낮은 것부터다.
     */
    fun possibleStarts(reservePriceRange: Int): List<BigDecimal> {
        val possible = PlannedPriceDistribution.of(reservePriceRange).possibleRates
        return STARTS.filter { (it + WIDTH).toDouble() > possible.start + TOUCHING && it.toDouble() < possible.endInclusive - TOUCHING }
    }

    /**
     * 추첨 확률대로라면 예정가격이 구간마다 나올 비율을 구한다.
     *
     * @param reservePriceRanges 개찰마다의 예비가격 범위(±2%면 2, ±3%면 3)
     * @return [STARTS]와 같은 순서의 비율(0~1). 개찰이 없으면 모두 0이다.
     */
    fun plannedPriceShares(reservePriceRanges: Collection<Int>): List<Double> {
        val openingCounts = reservePriceRanges.groupingBy { it }.eachCount()
        return STARTS.map { from ->
            openingCounts.entries.sumOf { (range, count) -> chanceFrom(from, PlannedPriceDistribution.of(range)) * count } /
                maxOf(reservePriceRanges.size, 1)
        }
    }

    private fun chanceFrom(
        from: BigDecimal,
        distribution: PlannedPriceDistribution,
    ): Double = distribution.probabilityAtMost((from + WIDTH).toDouble()) - distribution.probabilityAtMost(from.toDouble())
}
