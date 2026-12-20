package kr.co.mate.mate_api.adapter.input.web.bid.request

import tools.jackson.core.JsonParser
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.json.JsonMapper

/**
 * 원문 JSON의 소수를 double로 거치지 않고 BigDecimal 그대로 읽는다.
 * 단가계약 소수 기초금액(bssamt)이 따옴표 없는 숫자로 와도 정밀도를 잃지 않게 한다. 공용 HTTP mapper 설정은 바꾸지 않는다.
 * PostgreSQL JSONB 숫자에 담을 수 없는 자릿수(1E-20000 같은 값)는 저장 오류 대신 잘못된 요청으로 거절한다.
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
            isNumber -> decimalValue().let { it.scale() <= MAX_SCALE && it.precision() - it.scale() <= MAX_INTEGER_DIGITS }
            isContainer -> values().all { it.fitsPostgresNumeric() }
            else -> true
        }

    private companion object {
        // PostgreSQL numeric 한도: 소수점 앞 131072자리, 소수점 뒤 16383자리
        const val MAX_INTEGER_DIGITS = 131_072
        const val MAX_SCALE = 16_383

        // 요청 본문 중간의 payload 칸만 읽으므로, 값 뒤에 남은 바깥 객체 토큰을 오류로 보지 않게 한다.
        val DECIMAL_MAPPER: JsonMapper =
            JsonMapper
                .builder()
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .build()
    }
}
