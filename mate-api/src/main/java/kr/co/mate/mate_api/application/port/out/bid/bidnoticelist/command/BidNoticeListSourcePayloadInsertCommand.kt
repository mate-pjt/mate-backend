package kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.command

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * 나라장터 공고 목록 원문 JSON을 DB에 저장할 때 persistence adapter로 넘기는 값이다.
 */
data class BidNoticeListSourcePayloadInsertCommand(
    val processingJobId: Long,
    val source: String,
    val operation: NaraSourceOperation,
    val collectionMode: SourceCollectionMode,
    val requestKey: String,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
    val itemCount: Int,
    val collectionRunId: Long? = null,
    val collectionOperation: NaraCollectionRunOperation? = null,
    val savedAt: OffsetDateTime,
)
