package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultItemContainerReadResult
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultItemContainerReader
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

/** 업무 envelope를 판정하지 않고 raw item container에 보이는 항목 수만 계산한다. */
@Component
class BidNoticeResultRawItemCounter(
    private val itemContainerReader: NaraBidResultItemContainerReader,
) {
    /** 원문 저장 전에 지원되는 BID_RESULT item container의 항목 수를 계산한다. */
    fun count(payloadJson: JsonNode): Int {
        val body =
            payloadJson
                .path("response")
                .path("body")
        return when (val readResult = itemContainerReader.read(body)) {
            is NaraBidResultItemContainerReadResult.Resolved -> readResult.items.size
            NaraBidResultItemContainerReadResult.Invalid -> 0
        }
    }
}
