package kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.result

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import tools.jackson.databind.JsonNode

data class BidNoticeListSourcePayloadResult(
    val id: Long,
    val processingJobId: Long?,
    val requestKey: String,
    val payloadJson: JsonNode,
    val itemCount: Int,
    val collectionRunId: Long?,
    val collectionOperation: NaraCollectionRunOperation?,
    val duplicate: Boolean,
    val source: String? = null,
    val sourceOperation: String? = null,
    val collectionMode: String? = null,
    val requestParams: JsonNode? = null,
)
