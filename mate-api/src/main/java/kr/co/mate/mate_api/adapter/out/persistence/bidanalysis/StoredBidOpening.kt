package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import java.math.BigDecimal

private const val STORED_RATE_SCALE = 4

/** 소수 넷째 자리까지인 비율(%)을 정수로 바꾼다. 잘못 입력해 터무니없이 큰 금액은 정수의 끝값으로 모은다. */
internal fun BigDecimal.toStoredRate(): Int =
    movePointRight(STORED_RATE_SCALE)
        .toBigInteger()
        .coerceIn(Int.MIN_VALUE.toBigInteger(), Int.MAX_VALUE.toBigInteger())
        .toInt()
