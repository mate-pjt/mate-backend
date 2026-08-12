package kr.co.mate.mate_api.application.service.bid.bidresult

import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

/** 업무 envelope를 판정하지 않고 raw item container에 보이는 항목 수만 계산한다. */
@Component
class BidNoticeResultRawItemCounter {
    fun count(payloadJson: JsonNode): Int {
        val item =
            payloadJson
                .path("response")
                .path("body")
                .path("items")
                .path("item")
        return when {
            item.isArray -> item.size()
            item.isObject -> 1
            else -> 0
        }
    }
}
