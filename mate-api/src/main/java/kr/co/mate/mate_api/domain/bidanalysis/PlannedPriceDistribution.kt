package kr.co.mate.mate_api.domain.bidanalysis

import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * 예비가격을 모를 때, 예정가격이 기초금액의 몇 %로 정해질지의 확률분포다.
 *
 * 나라장터는 예비가격 범위를 15칸으로 나눠 칸마다 하나씩 고르게 만들고, 그중 네 개를 뽑아 평균한다. ±2%는 같은 폭의 15칸이고
 * ±3%는 100% 아래가 8칸, 위가 7칸이다. 네 예비가격의 합은 균등분포 네 개의 합이므로 1,365가지 조합의 누적분포를 더해 정확히 구한다.
 */
class PlannedPriceDistribution private constructor(
    private val edges: List<Double>,
) {
    /** 예정가격이 정해질 수 있는 비율(%). 가장 낮은 네 칸이나 가장 높은 네 칸에서만 뽑혀도 이 밖으로 나가지 않는다. */
    val possibleRates: ClosedFloatingPointRange<Double> =
        edges.take(ReservePriceDraw.DRAWN_COUNT).average()..edges.takeLast(ReservePriceDraw.DRAWN_COUNT).average()

    /** 가장 낮은 비율부터 0.001%p 간격으로 구해 둔 누적 확률 */
    private val cumulative = cumulativeProbabilities()

    /**
     * 예정가격이 이 비율 이하로 정해질 확률을 구한다.
     *
     * @param rate 기초금액 대비 비율(%)
     * @return 0부터 1까지의 확률
     */
    fun probabilityAtMost(rate: Double): Double {
        val position = (rate - edges.first()) / STEP
        if (position <= 0) return 0.0
        if (position >= cumulative.lastIndex) return 1.0
        val index = position.toInt()
        return cumulative[index] + (cumulative[index + 1] - cumulative[index]) * (position - index)
    }

    /** 네 예비가격의 합이 [at]을 넘으면 넘은 만큼의 네제곱에 [weight]를 곱해 누적 확률에 더한다. */
    private class Term(
        val at: Double,
        var weight: Double = 0.0,
    )

    private fun cumulativeProbabilities(): DoubleArray {
        val terms = HashMap<Long, Term>()
        for (draw in DRAWS) {
            val volume = draw.fold(1.0) { product, slot -> product * (edges[slot + 1] - edges[slot]) }
            val weight = 1.0 / (FACTORIAL_OF_FOUR * DRAWS.size * volume)
            for (corner in 0 until (1 shl draw.size)) {
                val at = draw.withIndex().sumOf { (index, slot) -> edges[slot + (corner shr index and 1)] }
                val term = terms.getOrPut((at * SAME_POSITION_SCALE).roundToLong()) { Term(at) }
                term.weight += if (Integer.bitCount(corner) % 2 == 0) weight else -weight
            }
        }
        return DoubleArray(((edges.last() - edges.first()) / STEP).roundToLong().toInt() + 1) { index ->
            val sum = (edges.first() + index * STEP) * ReservePriceDraw.DRAWN_COUNT
            terms.values.sumOf { it.weight * max(sum - it.at, 0.0).pow(ReservePriceDraw.DRAWN_COUNT) }.coerceIn(0.0, 1.0)
        }
    }

    companion object {
        private const val STEP = 0.001
        private const val FACTORIAL_OF_FOUR = 24
        private const val SAME_POSITION_SCALE = 1e6

        /** 15칸에서 네 칸을 고르는 1,365가지 */
        private val DRAWS: List<List<Int>> =
            (0 until (1 shl ReservePriceDraw.RESERVE_PRICE_COUNT))
                .filter { Integer.bitCount(it) == ReservePriceDraw.DRAWN_COUNT }
                .map { chosen -> (0 until ReservePriceDraw.RESERVE_PRICE_COUNT).filter { chosen shr it and 1 == 1 } }
        private val TWO_PERCENT by lazy { PlannedPriceDistribution(split(98.0, 102.0, 15) + 102.0) }
        private val THREE_PERCENT by lazy { PlannedPriceDistribution(split(97.0, 100.0, 8) + split(100.0, 103.0, 7) + 103.0) }

        /**
         * 예비가격 범위에 맞는 분포를 고른다.
         *
         * @param reservePriceRange ±2%면 2, ±3%면 3
         * @return 처음 한 번만 계산해 함께 쓰는 분포
         */
        fun of(reservePriceRange: Int): PlannedPriceDistribution =
            when (reservePriceRange) {
                2 -> TWO_PERCENT
                3 -> THREE_PERCENT
                else -> throw IllegalArgumentException("예비가격 범위는 2나 3이어야 합니다. range=$reservePriceRange")
            }

        private fun split(
            from: Double,
            to: Double,
            count: Int,
        ): List<Double> = List(count) { from + (to - from) * it / count }
    }
}
