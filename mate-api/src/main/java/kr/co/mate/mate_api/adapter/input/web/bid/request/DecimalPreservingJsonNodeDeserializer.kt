package kr.co.mate.mate_api.adapter.input.web.bid.request

import tools.jackson.core.JsonParser
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal

/**
 * 원문 JSON의 소수를 double로 거치지 않고 BigDecimal 그대로 읽는다.
 * 단가계약 소수 기초금액(bssamt)이 따옴표 없는 숫자로 와도 정밀도를 잃지 않게 한다. 공용 HTTP mapper 설정은 바꾸지 않는다.
 * 저장 뒤 다시 읽을 수 없는 숫자(1E-20000처럼 펼치면 Jackson 숫자 길이 한도 1,000자를 넘는 값)는 저장 오류 대신 잘못된 요청으로 거절한다.
 */
class DecimalPreservingJsonNodeDeserializer : ValueDeserializer<JsonNode>() {
    override fun deserialize(
        p: JsonParser,
        ctxt: DeserializationContext,
    ): JsonNode {
        val node = DECIMAL_MAPPER.readTree(p) as JsonNode
        if (!node.fitsPostgresNumeric()) {
            ctxt.reportInputMismatch<Any>(JsonNode::class.java, "JSON 숫자가 저장할 수 있는 자릿수를 넘습니다.")
        }
        return node
    }

    private fun JsonNode.fitsPostgresNumeric(): Boolean =
        when {
            isNumber -> decimalValue().plainDigitCount() <= MAX_PLAIN_DIGITS
            isContainer -> values().all { it.fitsPostgresNumeric() }
            else -> true
        }

    /** JSONB가 지수 없이 펼쳐 저장할 때의 숫자 자릿수. 지수가 커도 넘치지 않도록 Long으로 계산한다. */
    private fun BigDecimal.plainDigitCount(): Long {
        val integerDigits = maxOf(precision().toLong() - scale().toLong(), 1L)
        return integerDigits + maxOf(scale().toLong(), 0L)
    }

    private companion object {
        // JSONB에서 원문을 다시 읽는 Jackson 기본 숫자 길이 한도(1,000자)에서 부호·소수점 자리를 뺀 값
        const val MAX_PLAIN_DIGITS = 998L

        // 요청 본문 중간의 payload 칸만 읽으므로, 값 뒤에 남은 바깥 객체 토큰을 오류로 보지 않게 한다.
        private val DECIMAL_MAPPER: JsonMapper =
            JsonMapper
                .builder()
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .build()
    }
}
