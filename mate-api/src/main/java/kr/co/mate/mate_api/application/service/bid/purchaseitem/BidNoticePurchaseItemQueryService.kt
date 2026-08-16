package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemQuery
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSectionResult
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemQueryPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemSectionReadModel
import kr.co.mate.mate_api.application.service.bid.BidNoticeSectionCollectionPolicy
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 현재 구매품목 section을 조회하고 없는 공고를 기존 공고 조회 오류로 변환한다. */
@Service
@Transactional(readOnly = true)
class BidNoticePurchaseItemQueryService(
    private val queryPort: BidNoticePurchaseItemQueryPort,
) : BidNoticePurchaseItemQueryUseCase {
    override fun get(query: BidNoticePurchaseItemQuery): BidNoticePurchaseItemSectionResult {
        val readModel =
            queryPort.find(query)
                ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다. id=${query.bidNoticeId}")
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

    private fun BidNoticePurchaseItemSectionReadModel.Summary.toResult(
        collectionStatus: kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus,
        contentStatus: kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus,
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
            BidNoticePurchaseItemDisplayPolicy.totalAmountAvailability(collectionStatus, contentStatus, totalAmount != null),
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
