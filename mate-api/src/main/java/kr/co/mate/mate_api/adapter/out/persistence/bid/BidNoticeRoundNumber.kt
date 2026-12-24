package kr.co.mate.mate_api.adapter.out.persistence.bid

import org.jooq.Field
import org.jooq.impl.DSL
import java.math.BigDecimal

/**
 * 공고 차수를 숫자 크기로 비교할 수 있게 바꾼다. 자릿수가 달라도 `99`가 `100`보다 앞선다.
 *
 * 숫자가 아닌 차수는 앞뒤를 정할 수 없으므로 NULL이 되어 어떤 차수보다도 앞서거나 뒤지지 않는다.
 * CAST를 CASE로 보호해 실행 순서가 달라져도 숫자가 아닌 원문 때문에 조회가 실패하지 않게 한다.
 *
 * @param order 원문 차수 열
 * @return 차수의 숫자 값. 숫자가 아니면 NULL
 */
internal fun bidNoticeRoundNumber(order: Field<String?>): Field<BigDecimal?> =
    DSL.field("CASE WHEN {0} ~ '^[0-9]+$' THEN {0}::numeric END", BigDecimal::class.java, order)
