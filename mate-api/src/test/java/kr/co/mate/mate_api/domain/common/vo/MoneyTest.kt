package kr.co.mate.mate_api.domain.common.vo

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal

class MoneyTest {
    @Test
    @DisplayName("wons(long) 팩토리 메서드 및 확장 프로퍼티로 객체가 정상 생성된다")
    fun wons_Long_Success() {
        val money = 1000L.wons // Kotlin 확장 프로퍼티 활용
        assertThat(money.longValue()).isEqualTo(1000L)
        assertThat(money.amount).isEqualByComparingTo(BigDecimal("1000.00"))
        assertThat(money.amount.scale()).isEqualTo(2)
    }

    @Test
    @DisplayName("wons(Int) 확장 프로퍼티로 객체가 정상 생성된다")
    fun wons_Int_Success() {
        val money = 1000.wons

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
    @DisplayName("같은 인스턴스와 equals 비교하면 true이다")
    fun equals_SameInstance_True() {
        val money = 1000L.wons

        assertThat(money.equals(money)).isTrue()
    }

    @Test
    @DisplayName("null 또는 다른 타입과 equals 비교하면 false이다")
    fun equals_NullOrDifferentType_False() {
        val money = 1000L.wons

        assertThat(money.equals(null)).isFalse()
        assertThat(money.equals("1000")).isFalse()
    }

    @Test
    @DisplayName("BigDecimal scale이 달라도 같은 금액이면 equals와 hashCode가 동일하다")
    fun equalsAndHashCode_DifferentBigDecimalScaleSameAmount_True() {
        val plain = Money.wons(BigDecimal("1000"))
        val scaled = Money.wons(BigDecimal("1000.0"))

        assertThat(plain).isEqualTo(scaled)
        assertThat(plain.hashCode()).isEqualTo(scaled.hashCode())
        assertThat(scaled.amount).isEqualTo(BigDecimal("1000.00"))
    }

    @Test
    @DisplayName("toString은 amount 문자열을 반환한다")
    fun toString_ReturnsAmountString() {
        val money = Money.wons(BigDecimal("1234.00"))

        assertThat(money.toString()).isEqualTo("1234.00")
    }

    @Test
    @DisplayName("소수점 둘째 자리까지 표현할 수 없는 금액은 MateException을 던진다")
    fun wons_BigDecimalMoreThanTwoDecimalPlaces_ThrowsMateException() {
        val exception =
            assertThrows<MateException> {
                Money.wons(BigDecimal("1234.567"))
            }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
    }

    @Test
    @DisplayName("원 단위가 아닌 소수 금액은 MateException을 던진다")
    fun wons_FractionalWon_ThrowsMateException() {
        val exception =
            assertThrows<MateException> {
                Money.wons(BigDecimal("1234.50"))
            }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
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
