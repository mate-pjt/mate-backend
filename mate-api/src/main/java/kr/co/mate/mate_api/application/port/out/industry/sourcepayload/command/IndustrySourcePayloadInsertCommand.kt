package kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command

import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * 업종 원문 snapshot을 DB에 처음 저장할 때 사용하는 command다.
 *
 * requestParams와 payloadJson은 나라장터 호출 파라미터와 응답 원문을 보존하기 위한 JSON 값이다.
 */
data class IndustrySourcePayloadInsertCommand(
    val source: String,
    val operation: String,
    val requestKey: String,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
    val itemCount: Int,
    val processingJobId: Long,
    val savedAt: OffsetDateTime,
    val syncRunId: Long? = null,
    val pageNo: Int? = null,
    val contentHash: String? = null,
)
