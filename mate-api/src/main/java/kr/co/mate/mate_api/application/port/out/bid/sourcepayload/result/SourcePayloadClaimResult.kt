package kr.co.mate.mate_api.application.port.out.bid.sourcepayload.result

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime
import java.util.UUID

/**
 * 정규화 worker가 실제로 처리할 원문 JSON 저장 데이터의 snapshot이다.
 *
 * processingToken은 나중에 완료/실패 저장 시 "아직 내 작업권이 맞는지" 확인하는 fencing 값으로 사용한다.
 */
data class SourcePayloadClaimResult(
    val id: Long,
    val processingToken: UUID,
    val payloadJson: JsonNode,
    val itemCount: Int,
    val status: SourcePayloadStatus,
    val processingAttemptCount: Int,
    val processingStartedAt: OffsetDateTime,
    val collectionRunId: Long?,
    val collectionOperation: NaraCollectionRunOperation?,
)
