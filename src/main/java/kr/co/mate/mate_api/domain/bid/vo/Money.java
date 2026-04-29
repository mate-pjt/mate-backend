package kr.co.mate.mate_api.domain.bid.vo;

import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.math.BigDecimal;

@Getter
@EqualsAndHashCode
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public class Money {
    
    public static final Money ZERO = Money.wons(0L);
    
    private final BigDecimal amount;

    public static Money wons(long amount) {
        return new Money(BigDecimal.valueOf(amount));
    }

    public static Money wons(BigDecimal amount) {
        return new Money(amount);
    }
    
    public long longValue() {
        return this.amount.longValue();
    }
}
