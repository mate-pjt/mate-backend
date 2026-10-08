package kr.co.mate.mate_api.application.port.input.industry.sourcepayload

import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * 업종 마스터 원문 ingest를 위해 web adapter에서 application service로 전달하는 command다.
 *
 * requestParams는 나라장터 호출 조건이고, payloadJson은 나라장터 응답 원문이다.
 */
data class IndustrySourcePayloadIngestCommand(
    val source: String,
    val operation: String,
    val requestKey: String,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
    val syncRunId: Long? = null,
    val pageNo: Int? = null,
)
