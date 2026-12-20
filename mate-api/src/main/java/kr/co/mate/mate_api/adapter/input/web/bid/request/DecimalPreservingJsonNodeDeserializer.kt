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
 */
class DecimalPreservingJsonNodeDeserializer : ValueDeserializer<JsonNode>() {
    override fun deserialize(
        p: JsonParser,
        ctxt: DeserializationContext,
    ): JsonNode = DECIMAL_MAPPER.readTree(p)

    private companion object {
        // 요청 본문 중간의 payload 칸만 읽으므로, 값 뒤에 남은 바깥 객체 토큰을 오류로 보지 않게 한다.
        val DECIMAL_MAPPER: JsonMapper =
            JsonMapper
                .builder()
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .build()
    }
}
