package kr.co.mate.mate_api.domain.bidanalysis

import java.math.BigDecimal
import java.math.RoundingMode

/** 추첨으로 나올 수 있는 예정가격 하나다. 예비가격은 무작위로 뽑히므로 조합 수가 많을수록 그 가격이 나올 확률이 높다. */
data class PlannedPriceCandidate(
    /** 뽑힌 네 예비가격의 평균을 나라장터처럼 0.01원 단위로 올린 금액 */
    val price: BigDecimal,
    /** 1,365개 조합 중 이 가격이 되는 조합 수 */
    val combinationCount: Int,
)

/**
 * 예비가격 15개 중 4개를 뽑아 예정가격을 정하는 나라장터 추첨이다.
 *
 * @param reservePrices 한 개찰의 예비가격 15개. 소수 둘째 자리까지 쓴다.
 * @throws IllegalArgumentException 예비가격이 15개가 아닌 경우
 */
class ReservePriceDraw(
    reservePrices: List<BigDecimal>,
) {
    /** 낮은 가격부터 정렬한 예정가격 후보. 가격이 같은 조합은 하나로 묶으며, 조합 수의 합은 항상 1,365다. */
    val candidates: List<PlannedPriceCandidate>

    init {
        require(reservePrices.size == RESERVE_PRICE_COUNT) { "예비가격은 ${RESERVE_PRICE_COUNT}개여야 합니다." }
        candidates =
            averagesOfFour(reservePrices)
                .groupingBy { it }
                .eachCount()
                .map { (price, count) -> PlannedPriceCandidate(price, count) }
                .sortedBy { it.price }
    }

    /**
     * 실제로 뽑힌 후보를 찾는다.
     *
     * 공개된 예정가격과 똑같은 후보가 먼저다. 나라장터가 더 긴 소수를 줄여 공개한 예비가격은 평균이 예정가격과 0.01원 어긋날 수
     * 있어, 똑같은 후보가 없을 때만 뽑힌 네 예비가격의 평균으로 찾는다.
     *
     * @param plannedPrice 나라장터가 공개한 예정가격(원)
     * @param drawnPrices 뽑혔다고 공개된 예비가격
     * @return 실제로 뽑힌 후보. 뽑힌 예비가격이 네 개가 아니거나 평균이 0.01원보다 크게 어긋나면 null이다.
     */
    fun actualCandidateOf(
        plannedPrice: BigDecimal,
        drawnPrices: List<BigDecimal>,
    ): PlannedPriceCandidate? =
        candidates.find { it.price.compareTo(plannedPrice) == 0 }
            ?: drawnPrices
                .takeIf { it.size == DRAWN_COUNT }
                ?.let { drawn -> candidates.find { it.price == plannedPriceOf(drawn) } }
                ?.takeIf { (it.price - plannedPrice).abs() <= PRICE_UNIT }

    companion object {
        /** 예비가격 수 */
        const val RESERVE_PRICE_COUNT = 15

        /** 예정가격을 정하려고 뽑는 예비가격 수 */
        const val DRAWN_COUNT = 4

        /** 15개 중 4개를 뽑는 조합 수 */
        const val COMBINATION_COUNT = 1365

        private const val PRICE_SCALE = 2
        private val PRICE_UNIT = BigDecimal("0.01")

        /**
         * 뽑힌 예비가격 네 개의 평균을 나라장터처럼 0.01원 단위로 올린다.
         *
         * @param drawnPrices 뽑힌 예비가격 네 개
         * @return 이 네 개가 뽑혔을 때의 예정가격(원)
         * @throws IllegalArgumentException 네 개가 아닌 경우
         */
        fun plannedPriceOf(drawnPrices: List<BigDecimal>): BigDecimal {
            require(drawnPrices.size == DRAWN_COUNT) { "예비가격 ${DRAWN_COUNT}개가 필요합니다." }
            return drawnPrices.reduce(BigDecimal::add).divide(DRAWN_COUNT.toBigDecimal(), PRICE_SCALE, RoundingMode.CEILING)
        }

        private fun averagesOfFour(prices: List<BigDecimal>): List<BigDecimal> {
            val last = prices.lastIndex
            return buildList(COMBINATION_COUNT) {
                for (a in 0..last) {
                    for (b in a + 1..last) {
                        for (c in b + 1..last) {
                            for (d in c + 1..last) {
                                add(plannedPriceOf(listOf(prices[a], prices[b], prices[c], prices[d])))
                            }
                        }
                    }
                }
            }
        }
    }
}
