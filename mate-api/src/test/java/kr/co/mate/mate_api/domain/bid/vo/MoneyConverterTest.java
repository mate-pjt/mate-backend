package kr.co.mate.mate_api.domain.bid.vo;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MoneyConverterTest {

    private final MoneyConverter converter = new MoneyConverter();

    @Test
    @DisplayName("Money 객체를 DB 컬럼(Long)으로 정상 변환한다")
    void convertToDatabaseColumn_Success() {
        Money money = Money.wons(50000L);
        Long dbValue = converter.convertToDatabaseColumn(money);
        assertThat(dbValue).isEqualTo(50000L);
    }

    @Test
    @DisplayName("Money 객체가 null일 경우 DB 컬럼도 null로 변환된다 (Null-Safety)")
    void convertToDatabaseColumn_Null_ReturnsNull() {
        Long dbValue = converter.convertToDatabaseColumn(null);
        assertThat(dbValue).isNull();
    }

    @Test
    @DisplayName("DB 컬럼(Long)을 Entity 속성(Money)으로 정상 복원한다")
    void convertToEntityAttribute_Success() {
        Long dbValue = 10000L;
        Money money = converter.convertToEntityAttribute(dbValue);
        assertThat(money).isNotNull();
        assertThat(money.longValue()).isEqualTo(10000L);
    }

    @Test
    @DisplayName("DB 컬럼(Long)이 null일 경우 Entity 속성도 null로 복원된다 (Null-Safety)")
    void convertToEntityAttribute_Null_ReturnsNull() {
        Money money = converter.convertToEntityAttribute(null);
        assertThat(money).isNull();
    }
}
