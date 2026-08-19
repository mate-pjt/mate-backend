package kr.co.mate.mate_api.application.port.input.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 공개 기초금액 section의 optional 분류 선택 요청이다. */
data class BidNoticeBaseAmountSectionQuery(
    val bidNoticeId: Long,
    val bidClsfcNo: String?,
)

/** 공고 유형에 맞는 기초금액 section을 조회하는 공개 application 경계다. */
fun interface BidNoticeBaseAmountSectionQueryUseCase {
    fun get(query: BidNoticeBaseAmountSectionQuery): BidNoticeBaseAmountSectionResult
}

/** 값과 수집 상태를 분리한 공개 기초금액 section 결과다. */
data class BidNoticeBaseAmountSectionResult(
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
    /** NOTICE 또는 CLASSIFICATION identity에 대응하는 공식 값과 제공 여부다. */
    data class Item(
        val bidClsfcNo: String?,
        val observedAt: OffsetDateTime?,
        val availability: BidNoticeValueAvailability,
        val baseAmount: Long?,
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
