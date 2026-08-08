package kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime
import java.util.UUID

data class PurchaseItemManualCollectionInsertCommand(
    val manualExecutionId: UUID,
    val idempotencyKey: String,
    val bidNoticeId: Long,
    val businessType: BidType,
    val collectionRunId: Long,
    val collectionTargetId: Long,
    val requestedByPrincipal: String,
    val requestedByOperatorId: Long?,
    val createdAt: OffsetDateTime,
)

data class PurchaseItemManualCollectionCompleteCommand(
    val requestId: Long,
    val processingToken: UUID,
    val status: BidNoticePurchaseItemManualCollectionStatus,
    val completedAt: OffsetDateTime,
)

data class PurchaseItemManualCollectionFailCommand(
    val requestId: Long,
    val processingToken: UUID,
    val errorCode: String,
    val errorMessage: String,
    val completedAt: OffsetDateTime,
)
