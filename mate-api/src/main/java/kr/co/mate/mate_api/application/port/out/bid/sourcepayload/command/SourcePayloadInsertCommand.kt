package kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

data class SourcePayloadInsertCommand(
    val source: String,
    val operation: NaraSourceOperation,
    val collectionMode: SourceCollectionMode,
    val requestKey: String,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
    val itemCount: Int,
)
