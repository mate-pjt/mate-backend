package kr.co.mate.mate_api.application.port.out.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemUnresolvedTarget
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemDirectPageCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemExternalFailureCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemFinalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.result.PurchaseItemAppliedResult
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.result.PurchaseItemExternalFailureResult
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.result.PurchaseItemFinalizeResult
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.result.PurchaseItemReconciliationResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemTargetOutcome
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.OffsetDateTime

interface BidNoticePurchaseItemCollectionPort {
    fun createSnapshot(
        collectionRunId: Long,
        createdAt: OffsetDateTime,
    ): PurchaseItemSnapshotRecord

    fun createManualTarget(
        collectionRunId: Long,
        bidNoticeId: Long,
        createdAt: OffsetDateTime,
    ): PurchaseItemTargetRecord

    fun findTargets(
        collectionRunId: Long,
        businessType: BidType,
    ): List<PurchaseItemTargetRecord>

    fun findTargetForUpdate(targetId: Long): PurchaseItemTargetRecord?

    fun acceptDirectPage(command: PurchaseItemDirectPageCommand): PurchaseItemTargetRecord

    fun reportExternalFailure(command: PurchaseItemExternalFailureCommand): PurchaseItemExternalFailureResult

    fun findSummary(
        collectionRunId: Long,
        lock: Boolean = false,
    ): PurchaseItemTargetSummary

    fun terminalizeDeletedTargets(
        collectionRunId: Long,
        resolvedAt: OffsetDateTime,
    ): Int

    fun findUnresolved(
        collectionRunId: Long,
        limit: Int,
    ): List<BidNoticePurchaseItemUnresolvedTarget>

    fun reconcile(
        collectionRunId: Long,
        completedAt: OffsetDateTime,
    ): PurchaseItemReconciliationResult

    fun findAppliedResult(targetId: Long): PurchaseItemAppliedResult
}

data class PurchaseItemSnapshotRecord(
    val collectionRunId: Long,
    val goodsCount: Int,
    val serviceCount: Int,
    val duplicate: Boolean,
) {
    val totalCount: Int get() = goodsCount + serviceCount
}

data class PurchaseItemTargetRecord(
    val id: Long,
    val collectionRunId: Long,
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val businessType: BidType,
    val directRequestKey: String,
    val outcome: BidNoticePurchaseItemTargetOutcome,
    val expectedDirectPayloadCount: Int?,
)

data class PurchaseItemTargetSummary(
    val selectedTargetCount: Long,
    val sourcePayloadReceivedTargetCount: Long,
    val externalCallFailedTargetCount: Long,
    val skippedTargetCount: Long = 0,
    val missingTargetCount: Long =
        selectedTargetCount - sourcePayloadReceivedTargetCount - externalCallFailedTargetCount - skippedTargetCount,
)

interface BidNoticePurchaseItemSourcePayloadPort {
    fun insert(command: PurchaseItemSourcePayloadInsertCommand): PurchaseItemSourcePayloadRecord

    fun findByProcessingJobId(processingJobId: Long): PurchaseItemSourcePayloadRecord?

    fun finalize(command: PurchaseItemFinalizeCommand): PurchaseItemFinalizeResult
}

data class PurchaseItemSourcePayloadRecord(
    val id: Long,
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
    val manualCollectionRequestId: Long?,
)

data class PurchaseItemStagingRow(
    val targetId: Long,
    val itemIndex: Int,
    val bidClsfcNo: String,
    val productSequenceNo: Int,
    val itemClassificationNo: String?,
    val itemClassificationName: String?,
    val detailedItemNo: String?,
    val detailedItemName: String?,
    val specification: String?,
    val quantity: BigDecimal?,
    val unit: String?,
    val unitPrice: BigDecimal?,
    val deliveryDeadline: String?,
    val deliveryDays: Int?,
    val deliveryPlace: String?,
    val deliveryCondition: String?,
)

data class PurchaseItemFailure(
    val itemIndex: Int,
    val targetId: Long?,
    val errorCode: String,
    val errorField: String?,
    val errorMessage: String,
    val rawItemJson: JsonNode,
)

interface BidNoticePurchaseItemQueryPort {
    fun find(query: BidNoticePurchaseItemSectionReadQuery): BidNoticePurchaseItemSectionReadModel?
}

/** 공통 catalog가 검증한 물품·용역 selection을 persistence 조회 범위로 전달한다. */
data class BidNoticePurchaseItemSectionReadQuery(
    val bidNoticeId: Long,
    val businessType: BidType,
    val bidClsfcNo: String?,
    val page: Int,
    val size: Int,
) {
    val offset: Int get() = page * size
}

data class BidNoticePurchaseItemSectionReadModel(
    val bidNoticeId: Long,
    val businessType: BidType,
    val status: BidNoticeEnrichmentStatus,
    val collectionFacts: BidNoticeSectionCollectionFacts,
    val sourceVersionAt: OffsetDateTime?,
    val lastSuccessfulCollectedAt: OffsetDateTime?,
    val summary: Summary,
    val items: List<Item>,
    val totalElements: Long,
) {
    data class Summary(
        val itemCount: Long,
        val totalQuantity: BigDecimal?,
        val totalAmount: BigDecimal?,
        val quantityValueCount: Long,
        val unitPriceValueCount: Long,
        val minUnitPrice: BigDecimal?,
        val maxUnitPrice: BigDecimal?,
    )

    data class Item(
        val bidClsfcNo: String,
        val productSequenceNo: Int,
        val itemClassificationNo: String?,
        val itemClassificationName: String?,
        val detailedItemNo: String?,
        val detailedItemName: String?,
        val specification: String?,
        val quantity: BigDecimal?,
        val unit: String?,
        val unitPrice: BigDecimal?,
        val deliveryDeadline: String?,
        val deliveryDays: Int?,
        val deliveryPlace: String?,
        val deliveryCondition: String?,
    )
}
