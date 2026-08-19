package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 구매품목 projection의 합계와 단가 부재 의미를 판정한다. */
internal object BidNoticePurchaseItemDisplayPolicy {
    fun contentStatus(
        collectionStatus: BidNoticeSectionCollectionStatus,
        contentStatus: BidNoticeEnrichmentStatus?,
    ): BidNoticeEnrichmentStatus {
        if (
            collectionStatus == BidNoticeSectionCollectionStatus.SUCCEEDED &&
            contentStatus !in setOf(BidNoticeEnrichmentStatus.HAS_ROWS, BidNoticeEnrichmentStatus.NO_ROWS)
        ) {
            invariantViolation("성공한 구매품목 section의 content 상태가 확정되지 않았습니다.")
        }
        return contentStatus ?: BidNoticeEnrichmentStatus.UNKNOWN
    }

    fun totalQuantityAvailability(
        collectionStatus: BidNoticeSectionCollectionStatus,
        contentStatus: BidNoticeEnrichmentStatus,
        itemCount: Long,
        quantityValueCount: Long,
        hasTotalQuantity: Boolean,
    ): BidNoticeValueAvailability =
        when {
            collectionStatus != BidNoticeSectionCollectionStatus.SUCCEEDED -> BidNoticeValueAvailability.NOT_EVALUATED
            itemCount == 0L -> BidNoticeValueAvailability.NOT_APPLICABLE
            contentStatus == BidNoticeEnrichmentStatus.NO_ROWS -> BidNoticeValueAvailability.NOT_APPLICABLE
            contentStatus != BidNoticeEnrichmentStatus.HAS_ROWS -> invariantViolation("성공한 구매품목 section 상태가 확정되지 않았습니다.")
            hasTotalQuantity && itemCount > 0 && quantityValueCount == itemCount -> BidNoticeValueAvailability.PROVIDED
            quantityValueCount == 0L -> BidNoticeValueAvailability.SOURCE_NOT_PROVIDED
            else -> BidNoticeValueAvailability.INCOMPLETE_INPUT
        }

    fun totalAmountAvailability(
        collectionStatus: BidNoticeSectionCollectionStatus,
        contentStatus: BidNoticeEnrichmentStatus,
        hasTotalAmount: Boolean,
        itemCount: Long = 1,
    ): BidNoticeValueAvailability =
        when {
            collectionStatus != BidNoticeSectionCollectionStatus.SUCCEEDED -> BidNoticeValueAvailability.NOT_EVALUATED
            itemCount == 0L -> BidNoticeValueAvailability.NOT_APPLICABLE
            contentStatus == BidNoticeEnrichmentStatus.NO_ROWS -> BidNoticeValueAvailability.NOT_APPLICABLE
            contentStatus != BidNoticeEnrichmentStatus.HAS_ROWS -> invariantViolation("성공한 구매품목 section 상태가 확정되지 않았습니다.")
            hasTotalAmount -> BidNoticeValueAvailability.PROVIDED
            else -> BidNoticeValueAvailability.INCOMPLETE_INPUT
        }

    fun unitPriceRangeAvailability(
        collectionStatus: BidNoticeSectionCollectionStatus,
        contentStatus: BidNoticeEnrichmentStatus,
        itemCount: Long,
        unitPriceValueCount: Long,
        hasRange: Boolean,
    ): BidNoticeValueAvailability =
        when {
            collectionStatus != BidNoticeSectionCollectionStatus.SUCCEEDED -> BidNoticeValueAvailability.NOT_EVALUATED
            itemCount == 0L -> BidNoticeValueAvailability.NOT_APPLICABLE
            contentStatus == BidNoticeEnrichmentStatus.NO_ROWS -> BidNoticeValueAvailability.NOT_APPLICABLE
            contentStatus != BidNoticeEnrichmentStatus.HAS_ROWS -> invariantViolation("성공한 구매품목 section 상태가 확정되지 않았습니다.")
            hasRange && itemCount > 0 && unitPriceValueCount == itemCount -> BidNoticeValueAvailability.PROVIDED
            unitPriceValueCount == 0L -> BidNoticeValueAvailability.SOURCE_NOT_PROVIDED
            else -> BidNoticeValueAvailability.INCOMPLETE_INPUT
        }

    fun itemUnitPriceAvailability(hasUnitPrice: Boolean): BidNoticeValueAvailability =
        if (hasUnitPrice) BidNoticeValueAvailability.PROVIDED else BidNoticeValueAvailability.SOURCE_NOT_PROVIDED

    private fun invariantViolation(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
