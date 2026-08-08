package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionClaimResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCreateResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionTerminalResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import java.util.UUID

data class BidNoticePurchaseItemManualCollectionCreateResponse(
    val requestId: Long,
    val manualExecutionId: UUID,
    val status: BidNoticePurchaseItemManualCollectionStatus,
    val collectionRunId: Long,
    val collectionTargetId: Long,
    val duplicate: Boolean,
)

fun BidNoticePurchaseItemManualCollectionCreateResult.toResponse() =
    BidNoticePurchaseItemManualCollectionCreateResponse(
        requestId,
        manualExecutionId,
        status,
        collectionRunId,
        collectionTargetId,
        duplicate,
    )

data class BidNoticePurchaseItemManualCollectionClaimResponse(
    val requestId: Long,
    val claimed: Boolean,
    val collectionRunId: Long?,
    val collectionMode: NaraCollectionMode?,
    val collectionOperation: NaraCollectionRunOperation?,
    val collectionTargetId: Long?,
    val bidNoticeId: Long?,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val businessType: BidType?,
    val sourceOperation: BidNoticePurchaseItemSourceOperation?,
    val directRequestKey: String?,
    val processingToken: UUID?,
    val triggerGeneration: Long,
)

fun BidNoticePurchaseItemManualCollectionClaimResult.toResponse() =
    BidNoticePurchaseItemManualCollectionClaimResponse(
        requestId,
        claimed,
        collectionRunId,
        collectionMode,
        collectionOperation,
        collectionTargetId,
        bidNoticeId,
        bidNtceNo,
        bidNtceOrd,
        businessType,
        sourceOperation,
        directRequestKey,
        processingToken,
        triggerGeneration,
    )

data class BidNoticePurchaseItemManualCollectionTerminalResponse(
    val requestId: Long,
    val status: BidNoticePurchaseItemManualCollectionStatus,
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val operationStatus: NaraCollectionRunOperationStatus,
    val duplicate: Boolean,
)

fun BidNoticePurchaseItemManualCollectionTerminalResult.toResponse() =
    BidNoticePurchaseItemManualCollectionTerminalResponse(
        requestId,
        status,
        collectionRunId,
        operation,
        operationStatus,
        duplicate,
    )
