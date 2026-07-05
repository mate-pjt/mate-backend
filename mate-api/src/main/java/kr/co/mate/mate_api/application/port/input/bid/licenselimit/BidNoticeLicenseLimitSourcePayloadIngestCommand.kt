package kr.co.mate.mate_api.application.port.input.bid.licenselimit

import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * 면허제한 원문 ingest를 위해 web adapter에서 application service로 전달하는 command다.
 *
 * requestParams는 나라장터 호출 조건이고, payloadJson은 나라장터 응답 원문이다.
 */
data class BidNoticeLicenseLimitSourcePayloadIngestCommand(
    val source: String,
    val operation: String,
    val requestKey: String,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
)
