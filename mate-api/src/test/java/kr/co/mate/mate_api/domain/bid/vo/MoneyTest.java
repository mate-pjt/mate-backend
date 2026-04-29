package kr.co.mate.mate_api.domain.bid.vo;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class MoneyTest {

    @Test
    @DisplayName("wons(long) 팩토리 메서드로 객체가 정상 생성된다")
    void wons_Long_Success() {
        Money money = Money.wons(1000L);
        assertThat(money.longValue()).isEqualTo(1000L);
    }

    @Test
    @DisplayName("wons(BigDecimal) 팩토리 메서드로 객체가 정상 생성된다")
    void wons_BigDecimal_Success() {
        Money money = Money.wons(BigDecimal.valueOf(5000));
        assertThat(money.longValue()).isEqualTo(5000L);
    }

    @Test
    @DisplayName("금액이 같으면 equals()와 hashCode()가 동일하다고 판단한다")
    void equalsAndHashCode_SameAmount_True() {
        Money m1 = Money.wons(3000L);
        Money m2 = Money.wons(BigDecimal.valueOf(3000));

        assertThat(m1).isEqualTo(m2);
        assertThat(m1.hashCode()).isEqualTo(m2.hashCode());
    }

    @Test
    @DisplayName("금액이 다르면 equals()가 다르다고 판단한다")
    void equals_DifferentAmount_False() {
        Money m1 = Money.wons(1000L);
        Money m2 = Money.wons(2000L);

        assertThat(m1).isNotEqualTo(m2);
    }

    @Test
    @DisplayName("ZERO 상수는 0L을 반환한다")
    void ZERO_Returns0L() {
        assertThat(Money.ZERO.longValue()).isEqualTo(0L);
    }

    @Test
    @DisplayName("Long.MAX_VALUE 같은 경계값도 정상적으로 보존된다")
    void wons_MaxLongValue_Success() {
        Money maxMoney = Money.wons(Long.MAX_VALUE);
        assertThat(maxMoney.longValue()).isEqualTo(Long.MAX_VALUE);
    }
}
