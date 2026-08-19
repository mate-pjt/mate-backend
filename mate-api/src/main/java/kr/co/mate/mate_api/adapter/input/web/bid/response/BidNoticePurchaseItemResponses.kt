package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemCollectionFailureResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSectionResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemTargetSnapshotResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemUnresolvedTargetsResult
import java.math.BigDecimal
import java.time.OffsetDateTime

data class BidNoticePurchaseItemTargetSnapshotResponse(
    val collectionRunId: Long,
    val operation: String,
    val selectedTargetCount: Int,
    val goodsTargetCount: Int,
    val serviceTargetCount: Int,
    val duplicate: Boolean,
)

fun BidNoticePurchaseItemTargetSnapshotResult.toResponse() =
    BidNoticePurchaseItemTargetSnapshotResponse(
        collectionRunId,
        "PURCHASE_ITEM",
        selectedTargetCount,
        goodsTargetCount,
        serviceTargetCount,
        duplicate,
    )

data class BidNoticePurchaseItemSourcePayloadIngestResponse(
    val sourcePayloadId: Long,
    val processingJobId: Long,
    val requestKey: String,
    val status: String,
    val duplicate: Boolean,
)

fun BidNoticePurchaseItemSourcePayloadIngestResult.toResponse() =
    BidNoticePurchaseItemSourcePayloadIngestResponse(
        sourcePayloadId,
        processingJobId,
        requestKey,
        status.name,
        duplicate,
    )

data class BidNoticePurchaseItemCollectionFailureResponse(
    val collectionRunId: Long,
    val collectionTargetId: Long,
    val outcome: String,
    val duplicate: Boolean,
)

fun BidNoticePurchaseItemCollectionFailureResult.toResponse() =
    BidNoticePurchaseItemCollectionFailureResponse(
        collectionRunId,
        collectionTargetId,
        outcome,
        duplicate,
    )

data class BidNoticePurchaseItemUnresolvedTargetsResponse(
    val collectionRunId: Long,
    val limit: Int,
    val targetCount: Int,
    val targets: List<Target>,
) {
    data class Target(
        val targetId: Long,
        val bidNoticeId: Long,
        val bidNtceNo: String,
        val bidNtceOrd: String,
        val businessType: String,
        val directRequestKey: String,
    )
}

fun BidNoticePurchaseItemUnresolvedTargetsResult.toResponse() =
    BidNoticePurchaseItemUnresolvedTargetsResponse(
        collectionRunId,
        limit,
        targets.size,
        targets.map {
            BidNoticePurchaseItemUnresolvedTargetsResponse.Target(
                it.targetId,
                it.bidNoticeId,
                it.bidNtceNo,
                it.bidNtceOrd,
                it.businessType.name,
                it.directRequestKey,
            )
        },
    )

data class BidNoticePurchaseItemSectionResponse(
    val bidNoticeId: Long,
    val businessType: String,
    val status: String,
    val sectionCollectionState: BidNoticeSectionCollectionState,
    val sourceVersionAt: OffsetDateTime?,
    val lastSuccessfulCollectedAt: OffsetDateTime?,
    val summary: Summary,
    val items: List<Item>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
) {
    data class Summary(
        val itemCount: Long,
        val totalQuantity: BigDecimal?,
        val totalQuantityAvailability: BidNoticeValueAvailability,
        val totalAmount: BigDecimal?,
        val totalAmountAvailability: BidNoticeValueAvailability,
        val minUnitPrice: BigDecimal?,
        val maxUnitPrice: BigDecimal?,
        val unitPriceRangeAvailability: BidNoticeValueAvailability,
    )

    data class Item(
        val bidClsfcNo: String,
        val productSequenceNo: Int,
        val itemClassificationNo: String?,
        val itemClassificationName: String?,
        val detailedItemNo: String?,
        val detailedItemName: String?,
        val specification: String?,
        val specificationType: String,
        val quantity: BigDecimal?,
        val unit: String?,
        val unitPrice: BigDecimal?,
        val unitPriceAvailability: BidNoticeValueAvailability,
        val deliveryDeadline: String?,
        val deliveryDays: Int?,
        val deliveryPlace: String?,
        val deliveryCondition: String?,
    )
}

fun BidNoticePurchaseItemSectionResult.toResponse() =
    BidNoticePurchaseItemSectionResponse(
        bidNoticeId,
        businessType.name,
        status.name,
        sectionCollectionState,
        sourceVersionAt,
        lastSuccessfulCollectedAt,
        BidNoticePurchaseItemSectionResponse.Summary(
            summary.itemCount,
            summary.totalQuantity,
            summary.totalQuantityAvailability,
            summary.totalAmount,
            summary.totalAmountAvailability,
            summary.minUnitPrice,
            summary.maxUnitPrice,
            summary.unitPriceRangeAvailability,
        ),
        items.map {
            BidNoticePurchaseItemSectionResponse.Item(
                it.bidClsfcNo,
                it.productSequenceNo,
                it.itemClassificationNo,
                it.itemClassificationName,
                it.detailedItemNo,
                it.detailedItemName,
                it.specification,
                it.specificationType.name,
                it.quantity,
                it.unit,
                it.unitPrice,
                it.unitPriceAvailability,
                it.deliveryDeadline,
                it.deliveryDays,
                it.deliveryPlace,
                it.deliveryCondition,
            )
        },
        page,
        size,
        totalElements,
        totalPages,
    )
