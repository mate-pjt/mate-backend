package kr.co.mate.mate_api.domain.bid.vo

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class MoneyConverterTest {
    private val converter = MoneyConverter()

    @Test
    @DisplayName("Money 객체를 DB 컬럼(Long)으로 정상 변환한다")
    fun convertToDatabaseColumn_Success() {
        val money = 50000L.wons
        val dbValue = converter.convertToDatabaseColumn(money)
        assertThat(dbValue).isEqualTo(50000L)
    }

    @Test
    @DisplayName("Money 객체가 null일 경우 DB 컬럼도 null로 변환된다 (Null-Safety)")
    fun convertToDatabaseColumn_Null_ReturnsNull() {
        val dbValue = converter.convertToDatabaseColumn(null)
        assertThat(dbValue).isNull()
    }

    @Test
    @DisplayName("DB 컬럼(Long)을 Entity 속성(Money)으로 정상 복원한다")
    fun convertToEntityAttribute_Success() {
        val dbValue = 10000L
        val money = converter.convertToEntityAttribute(dbValue)
        assertThat(money).isNotNull()
        assertThat(money?.longValue()).isEqualTo(10000L)
    }

    @Test
    @DisplayName("scale만 다른 같은 금액은 DB 변환 후에도 동일한 Money로 복원된다")
    fun roundTrip_SameAmountWithDifferentScale_RestoresEquivalentMoney() {
        val money = Money.wons(BigDecimal("1000.0"))

        val restored = converter.convertToEntityAttribute(converter.convertToDatabaseColumn(money))

        assertThat(restored).isEqualTo(1000L.wons)
        assertThat(restored?.amount).isEqualTo(BigDecimal("1000.00"))
    }

    @Test
    @DisplayName("DB 컬럼(Long)이 null일 경우 Entity 속성도 null로 복원된다 (Null-Safety)")
    fun convertToEntityAttribute_Null_ReturnsNull() {
        val money = converter.convertToEntityAttribute(null)
        assertThat(money).isNull()
    }
}
