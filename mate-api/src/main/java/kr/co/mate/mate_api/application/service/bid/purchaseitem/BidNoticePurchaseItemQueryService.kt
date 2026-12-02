package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemQuery
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSectionResult
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemQueryPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemSectionReadModel
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemSectionReadQuery
import kr.co.mate.mate_api.application.service.bid.BidNoticeSectionCollectionPolicy
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelection
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionQuery
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionResolver
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** 현재 구매품목 section을 조회하고 없는 공고를 기존 공고 조회 오류로 변환한다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class BidNoticePurchaseItemQueryService(
    private val selectionResolver: BidNoticeClassificationSelectionResolver,
    private val queryPort: BidNoticePurchaseItemQueryPort,
) : BidNoticePurchaseItemQueryUseCase {
    override fun get(query: BidNoticePurchaseItemQuery): BidNoticePurchaseItemSectionResult {
        val selection =
            selectionResolver.resolve(
                BidNoticeClassificationSelectionQuery(query.bidNoticeId, query.bidClsfcNo),
            )
        val selectedBidClsfcNo = selection.selectedBidClsfcNo()
        val readModel =
            queryPort.find(
                BidNoticePurchaseItemSectionReadQuery(
                    bidNoticeId = selection.bidNoticeId,
                    businessType = selection.businessType,
                    bidClsfcNo = selectedBidClsfcNo,
                    page = query.page,
                    size = query.size,
                ),
            ) ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다. id=${query.bidNoticeId}")
        val collectionState = BidNoticeSectionCollectionPolicy.projectEnrichment(readModel.collectionFacts)
        return BidNoticePurchaseItemSectionResult(
            bidNoticeId = readModel.bidNoticeId,
            businessType = readModel.businessType,
            status = readModel.status,
            sectionCollectionState = collectionState,
            sourceVersionAt = readModel.sourceVersionAt,
            lastSuccessfulCollectedAt = readModel.lastSuccessfulCollectedAt,
            summary = readModel.summary.toResult(collectionState.status, readModel.status),
            items = readModel.items.map { it.toResult() },
            page = query.page,
            size = query.size,
            totalElements = readModel.totalElements,
        )
    }

    /** 구매품목이 지원하는 물품·용역 selection만 persistence 범위로 변환한다. */
    private fun BidNoticeClassificationSelection.selectedBidClsfcNo(): String? =
        when (this) {
            is BidNoticeClassificationSelection.AllClassifications -> null
            is BidNoticeClassificationSelection.SelectedClassification -> classification.bidClsfcNo
            is BidNoticeClassificationSelection.Notice ->
                throw MateException(
                    GlobalErrorCode.INVALID_INPUT_VALUE,
                    "공사 공고는 구매품목 section을 지원하지 않습니다.",
                )
        }

    private fun BidNoticePurchaseItemSectionReadModel.Summary.toResult(
        collectionStatus: BidNoticeSectionCollectionStatus,
        contentStatus: BidNoticeEnrichmentStatus,
    ) = BidNoticePurchaseItemSectionResult.Summary(
        itemCount = itemCount,
        totalQuantity = totalQuantity,
        totalQuantityAvailability =
            BidNoticePurchaseItemDisplayPolicy.totalQuantityAvailability(
                collectionStatus,
                contentStatus,
                itemCount,
                quantityValueCount,
                totalQuantity != null,
            ),
        totalAmount = totalAmount,
        totalAmountAvailability =
            BidNoticePurchaseItemDisplayPolicy.totalAmountAvailability(
                collectionStatus,
                contentStatus,
                totalAmount != null,
                itemCount,
            ),
        minUnitPrice = minUnitPrice,
        maxUnitPrice = maxUnitPrice,
        unitPriceRangeAvailability =
            BidNoticePurchaseItemDisplayPolicy.unitPriceRangeAvailability(
                collectionStatus,
                contentStatus,
                itemCount,
                unitPriceValueCount,
                minUnitPrice != null && maxUnitPrice != null,
            ),
    )

    private fun BidNoticePurchaseItemSectionReadModel.Item.toResult() =
        BidNoticePurchaseItemSectionResult.Item(
            bidClsfcNo,
            productSequenceNo,
            itemClassificationNo,
            itemClassificationName,
            detailedItemNo,
            detailedItemName,
            specification,
            BidNoticePurchaseItemSpecificationPolicy.classify(specification),
            quantity,
            unit,
            unitPrice,
            deliveryDeadline,
            deliveryDays,
            deliveryPlace,
            deliveryCondition,
            BidNoticePurchaseItemDisplayPolicy.itemUnitPriceAvailability(unitPrice != null),
        )
}
