package kr.co.mate.mate_api.domain.bidanalysis

import java.math.BigDecimal

/**
 * 발주기관이 예비가격 15개를 기초금액의 몇 % 안에서 만들었는지 알아낸다.
 *
 * 나라장터는 그 범위를 15칸으로 나눠 칸마다 예비가격을 하나씩 만든다. 그래서 가장 바깥 예비가격은 언제나 첫 칸이나 마지막 칸에
 * 들고, 100%에서 떨어진 거리로 범위를 가릴 수 있다. ±2%는 같은 폭의 15칸이고, ±3%는 100% 아래가 8칸, 위가 7칸이다.
 */
object ReservePriceRangePolicy {
    private val TWO_PERCENT = BigDecimal("1.7333")..BigDecimal("2")
    private val THREE_PERCENT = BigDecimal("2.625")..BigDecimal("3")
    private val BASE_RATE = BigDecimal(100)

    /**
     * 예비가격이 흩어진 폭으로 범위를 고른다.
     *
     * @param rates 예비가격 15개의 기초금액 대비 비율(%)
     * @return ±2%면 2, ±3%면 3. 두 범위로 만들 수 없는 예비가격이면 null
     */
    fun infer(rates: List<BigDecimal>): Int? =
        when (rates.maxOf { (it - BASE_RATE).abs() }) {
            in TWO_PERCENT -> 2
            in THREE_PERCENT -> 3
            else -> null
        }
}
