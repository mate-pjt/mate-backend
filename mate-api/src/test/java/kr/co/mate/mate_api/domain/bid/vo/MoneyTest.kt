package kr.co.mate.mate_api.domain.bid.vo

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class MoneyTest {
    @Test
    @DisplayName("wons(long) 팩토리 메서드 및 확장 프로퍼티로 객체가 정상 생성된다")
    fun wons_Long_Success() {
        val money = 1000L.wons // Kotlin 확장 프로퍼티 활용
        assertThat(money.longValue()).isEqualTo(1000L)
    }

    @Test
    @DisplayName("wons(BigDecimal) 팩토리 메서드로 객체가 정상 생성된다")
    fun wons_BigDecimal_Success() {
        val money = Money.wons(BigDecimal.valueOf(5000))
        assertThat(money.longValue()).isEqualTo(5000L)
    }

    @Test
    @DisplayName("금액이 같으면 equals()와 hashCode()가 동일하다고 판단한다")
    fun equalsAndHashCode_SameAmount_True() {
        val m1 = 3000L.wons
        val m2 = Money.wons(BigDecimal.valueOf(3000))

        assertThat(m1).isEqualTo(m2)
        assertThat(m1.hashCode()).isEqualTo(m2.hashCode())
    }

    @Test
    @DisplayName("금액이 다르면 equals()가 다르다고 판단한다")
    fun equals_DifferentAmount_False() {
        val m1 = 1000L.wons
        val m2 = 2000L.wons

        assertThat(m1).isNotEqualTo(m2)
    }

    @Test
    @DisplayName("ZERO 상수는 0L을 반환한다")
    fun zeroReturns0L() {
        assertThat(Money.ZERO.longValue()).isEqualTo(0L)
    }

    @Test
    @DisplayName("Long.MAX_VALUE 같은 경계값도 정상적으로 보존된다")
    fun wons_MaxLongValue_Success() {
        val maxMoney = Long.MAX_VALUE.wons
        assertThat(maxMoney.longValue()).isEqualTo(Long.MAX_VALUE)
    }
}
