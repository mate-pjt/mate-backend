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

/** 나라장터가 공개한 추첨 결과다. */
data class AnnouncedDraw(
    /** 공개된 예정가격(원) */
    val plannedPrice: BigDecimal,
    /** 뽑혔다고 공개된 예비가격. 네 개가 모두 공개되지 않은 개찰도 있다. */
    val drawnPrices: List<BigDecimal>,
)

/**
 * 예비가격 15개 중 4개를 뽑아 예정가격을 정하는 나라장터 추첨이다.
 *
 * 나라장터가 더 긴 소수를 줄여 공개한 예비가격은 평균이 공개된 예정가격과 0.01원 어긋날 수 있다. 이때 실제로 뽑힌 네 개의
 * 평균은 공개된 예정가격으로 바꿔 놓아, 후보로 계산한 탈락선과 1순위가 실제 개찰과 달라지지 않게 한다.
 *
 * @param reservePrices 한 개찰의 예비가격 15개. 소수 둘째 자리까지 쓴다.
 * @param announced 나라장터가 공개한 추첨 결과. 모르면 null이다.
 * @throws IllegalArgumentException 예비가격이 15개가 아닌 경우
 */
class ReservePriceDraw(
    reservePrices: List<BigDecimal>,
    announced: AnnouncedDraw? = null,
) {
    /** 공개된 네 예비가격의 평균을 공개된 예정가격으로 바꾸는 표. 바꿀 것이 없으면 비어 있다. */
    private val announcedPrices: Map<BigDecimal, BigDecimal> = announced?.priceByAverage().orEmpty()

    /** 낮은 가격부터 정렬한 예정가격 후보. 가격이 같은 조합은 하나로 묶으며, 조합 수의 합은 항상 1,365다. */
    val candidates: List<PlannedPriceCandidate>

    /** 실제로 뽑힌 후보. 추첨 결과를 모르거나 공개된 예정가격과 같은 후보가 없으면 null이다. */
    val actualCandidate: PlannedPriceCandidate?

    init {
        require(reservePrices.size == RESERVE_PRICE_COUNT) { "예비가격은 ${RESERVE_PRICE_COUNT}개여야 합니다." }
        candidates =
            combinationsOfFour(reservePrices)
                .groupingBy(::plannedPriceOf)
                .eachCount()
                .map { (price, count) -> PlannedPriceCandidate(price, count) }
                .sortedBy { it.price }
        actualCandidate = announced?.let { result -> candidates.find { it.price.compareTo(result.plannedPrice) == 0 } }
    }

    /**
     * 예비가격 네 개가 뽑혔을 때의 예정가격을 구한다.
     *
     * @param drawnPrices 뽑힌 예비가격 네 개
     * @return 네 개의 평균을 나라장터처럼 0.01원 단위로 올린 금액. 실제로 뽑힌 네 개라면 공개된 예정가격이다.
     * @throws IllegalArgumentException 네 개가 아닌 경우
     */
    fun plannedPriceOf(drawnPrices: List<BigDecimal>): BigDecimal {
        require(drawnPrices.size == DRAWN_COUNT) { "예비가격 ${DRAWN_COUNT}개가 필요합니다." }
        val average = averageOf(drawnPrices)
        return announcedPrices[average] ?: average
    }

    companion object {
        /** 예비가격 수 */
        const val RESERVE_PRICE_COUNT = 15

        /** 예정가격을 정하려고 뽑는 예비가격 수 */
        const val DRAWN_COUNT = 4

        /** 15개 중 4개를 뽑는 조합 수 */
        const val COMBINATION_COUNT = 1365

        private const val PRICE_SCALE = 2
        private val PRICE_UNIT = BigDecimal("0.01")

        private fun averageOf(fourPrices: List<BigDecimal>): BigDecimal =
            fourPrices.reduce(BigDecimal::add).divide(DRAWN_COUNT.toBigDecimal(), PRICE_SCALE, RoundingMode.CEILING)

        private fun AnnouncedDraw.priceByAverage(): Map<BigDecimal, BigDecimal> {
            val average = drawnPrices.takeIf { it.size == DRAWN_COUNT }?.let(::averageOf) ?: return emptyMap()
            val isSamePrice = (average - plannedPrice).abs() <= PRICE_UNIT
            return if (isSamePrice) mapOf(average to plannedPrice.setScale(PRICE_SCALE)) else emptyMap()
        }

        private fun combinationsOfFour(prices: List<BigDecimal>): List<List<BigDecimal>> {
            val last = prices.lastIndex
            return buildList(COMBINATION_COUNT) {
                for (a in 0..last) {
                    for (b in a + 1..last) {
                        for (c in b + 1..last) {
                            for (d in c + 1..last) {
                                add(listOf(prices[a], prices[b], prices[c], prices[d]))
                            }
                        }
                    }
                }
            }
        }
    }
}
