package kr.co.mate.mate_api.domain.bidanalysis

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal

class ReservePriceRangePolicyTest {
    @ParameterizedTest(name = "가장 바깥 예비가격 {0}% → {1}")
    @CsvSource(
        // ±2%의 첫 칸은 98~98.2667%, 마지막 칸은 101.7333~102%다.
        "98.2667, 2",
        "98, 2",
        "101.7333, 2",
        "102, 2",
        // ±3%의 첫 칸은 97~97.375%다.
        "97.375, 3",
        "97, 3",
        "103, 3",
        // 어느 범위의 바깥 칸에도 들지 않는다.
        "98.2668, ",
        "97.3751, ",
        "96.9999, ",
        "102.0001, ",
    )
    fun `가장 바깥 예비가격이 드는 칸으로 범위를 가린다`(
        outermost: BigDecimal,
        expected: Int?,
    ) {
        val rates = List(14) { BigDecimal(100) } + outermost

        assertThat(ReservePriceRangePolicy.infer(rates)).isEqualTo(expected)
    }

    @ParameterizedTest(name = "공고에 적힌 {0}%부터 {1}%까지 → {2}")
    @CsvSource("-2.000000, 2, 2", "-3, 3.0, 3", "-2.5, 2.5, ", "-2, 0, ", "-2, 3, ", "0, 3, ", ", 3, ", "-3, , ")
    fun `공고에 적힌 범위는 양쪽이 같은 2나 3일 때만 고른다`(
        beginRate: BigDecimal?,
        endRate: BigDecimal?,
        expected: Int?,
    ) {
        assertThat(ReservePriceRangePolicy.of(beginRate, endRate)).isEqualTo(expected)
    }
}
