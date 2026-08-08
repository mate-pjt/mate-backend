package kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command

import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemFailure
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemStagingRow
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

data class PurchaseItemExternalFailureCommand(
    val collectionRunId: Long,
    val targetId: Long,
    val directRequestKey: String,
    val errorCode: String,
    val errorMessage: String,
    val failedAt: OffsetDateTime,
)

data class PurchaseItemDirectPageCommand(
    val collectionRunId: Long,
    val targetId: Long,
    val businessType: BidType,
    val requestKey: String,
    val pageNo: Int,
    val targetPageCount: Int,
    val acceptedAt: OffsetDateTime,
)

data class PurchaseItemSourcePayloadInsertCommand(
    val processingJobId: Long,
    val requestKey: String,
    val source: String,
    val sourceOperation: String,
    val collectionMode: String,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
    val collectionRunId: Long,
    val businessType: BidType,
    val queryType: NaraBidNoticeQueryType,
    val pageNo: Int,
    val collectionTargetId: Long?,
    val targetPageCount: Int?,
    val itemCount: Int,
    val savedAt: OffsetDateTime,
    val manualCollectionRequestId: Long?,
)

data class PurchaseItemFinalizeCommand(
    val sourcePayloadId: Long,
    val processedAt: OffsetDateTime,
    val rows: List<PurchaseItemStagingRow>,
    val failures: List<PurchaseItemFailure>,
    val excludedItemCount: Int,
    val directTargetId: Long?,
)
