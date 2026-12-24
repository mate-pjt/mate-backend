package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSectionResult
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 공개 기초금액 section 응답이며 원문 payload와 내부 처리 식별자를 포함하지 않는다. */
data class BidNoticeBaseAmountSectionResponse(
    val bidNoticeId: Long,
    val businessType: BidType,
    val scope: BidNoticeBaseAmountScope,
    val requestedBidClsfcNo: String?,
    val publicationStatus: BidNoticeBaseAmountPublicationStatus,
    val classificationCatalogAvailability: BidNoticeValueAvailability,
    val lastCompleteSnapshotAt: OffsetDateTime?,
    val sectionCollectionState: BidNoticeSectionCollectionState,
    val items: List<Item>,
) {
    /** 선택된 identity의 제공 상태와 MAT-110 공식 값 전체 필드다. */
    data class Item(
        val bidClsfcNo: String?,
        val observedAt: OffsetDateTime?,
        val availability: BidNoticeValueAvailability,
        val baseAmount: BigDecimal?,
        val evaluationBaseAmount: Long?,
        val pureConstructionCost: Long?,
        val availableAmount: Long?,
        val baseAmountOpenedAt: OffsetDateTime?,
        val sourceInputAt: OffsetDateTime?,
        val reservePriceRangeBeginRate: BigDecimal?,
        val reservePriceRangeEndRate: BigDecimal?,
        val difficultyCoefficient: BigDecimal?,
        val otherGeneralExpenseBaseRate: BigDecimal?,
        val generalManagementBaseRate: BigDecimal?,
        val profitBaseRate: BigDecimal?,
        val laborCostBaseRate: BigDecimal?,
        val environmentConservationCost: Long?,
        val subcontractPaymentGuaranteeFee: Long?,
        val remark1: String?,
        val remark2: String?,
    )
}

/** Application section 결과를 원천 식별자가 없는 공개 응답으로 변환한다. */
fun BidNoticeBaseAmountSectionResult.toResponse() =
    BidNoticeBaseAmountSectionResponse(
        bidNoticeId = bidNoticeId,
        businessType = businessType,
        scope = scope,
        requestedBidClsfcNo = requestedBidClsfcNo,
        publicationStatus = publicationStatus,
        classificationCatalogAvailability = classificationCatalogAvailability,
        lastCompleteSnapshotAt = lastCompleteSnapshotAt,
        sectionCollectionState = sectionCollectionState,
        items = items.map { it.toResponse() },
    )

private fun BidNoticeBaseAmountSectionResult.Item.toResponse() =
    BidNoticeBaseAmountSectionResponse.Item(
        bidClsfcNo = bidClsfcNo,
        observedAt = observedAt,
        availability = availability,
        baseAmount = baseAmount,
        evaluationBaseAmount = evaluationBaseAmount,
        pureConstructionCost = pureConstructionCost,
        availableAmount = availableAmount,
        baseAmountOpenedAt = baseAmountOpenedAt,
        sourceInputAt = sourceInputAt,
        reservePriceRangeBeginRate = reservePriceRangeBeginRate,
        reservePriceRangeEndRate = reservePriceRangeEndRate,
        difficultyCoefficient = difficultyCoefficient,
        otherGeneralExpenseBaseRate = otherGeneralExpenseBaseRate,
        generalManagementBaseRate = generalManagementBaseRate,
        profitBaseRate = profitBaseRate,
        laborCostBaseRate = laborCostBaseRate,
        environmentConservationCost = environmentConservationCost,
        subcontractPaymentGuaranteeFee = subcontractPaymentGuaranteeFee,
        remark1 = remark1,
        remark2 = remark2,
    )
