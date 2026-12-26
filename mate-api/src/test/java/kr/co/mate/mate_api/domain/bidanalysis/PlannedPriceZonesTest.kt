package kr.co.mate.mate_api.domain.bidanalysis

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class PlannedPriceZonesTest {
    @Test
    fun `예정가격이 나올 비율은 예비가격 범위마다 더하면 1이다`() {
        for (ranges in listOf(listOf(2), listOf(3), listOf(2, 3, 3))) {
            assertThat(PlannedPriceZones.plannedPriceShares(ranges).sum()).isCloseTo(1.0, within(1e-9))
        }
        assertThat(PlannedPriceZones.plannedPriceShares(emptyList())).hasSize(60).containsOnly(0.0)
    }

    @Test
    fun `범위가 섞인 개찰은 개찰 수만큼 섞은 비율을 준다`() {
        val narrow = PlannedPriceZones.plannedPriceShares(listOf(2))
        val wide = PlannedPriceZones.plannedPriceShares(listOf(3))
        val zone = PlannedPriceZones.STARTS.indexOf(BigDecimal("100.0"))

        assertThat(narrow[zone]).isGreaterThan(wide[zone])
        assertThat(PlannedPriceZones.plannedPriceShares(listOf(3, 2, 3))[zone])
            .isCloseTo((narrow[zone] + 2 * wide[zone]) / 3, within(1e-12))
    }

    @Test
    fun `예정가격이 나올 수 있는 구간은 확률이 아주 낮아도 모두 찾는다`() {
        val ends = listOf(2, 3).map { range -> PlannedPriceZones.possibleStarts(range).let { it.first() to it.last() } }

        // ±2%는 98.4~101.6%, ±3%는 97.5625~102.3571% 사이에서만 정해진다.
        assertThat(ends).containsExactly(BigDecimal("98.4") to BigDecimal("101.5"), BigDecimal("97.5") to BigDecimal("102.3"))
    }

    @Test
    fun `비율은 시작 값을 포함한 구간에 든다`() {
        assertThat(PlannedPriceZones.startOf(BigDecimal("100.0000"))).isEqualTo(BigDecimal("100.0"))
        assertThat(PlannedPriceZones.startOf(BigDecimal("99.9999"))).isEqualTo(BigDecimal("99.9"))
        assertThat(PlannedPriceZones.STARTS.first()).isEqualTo(BigDecimal("97.0"))
        assertThat(PlannedPriceZones.STARTS.last()).isEqualTo(BigDecimal("102.9"))
    }
}
