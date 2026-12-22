package kr.co.mate.mate_api.application.port.input.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.MateException
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 사용자에게 보여줄 기초금액을 공고 전체 또는 선택한 분류 범위로 조회하는 값이다. */
data class BidNoticeBaseAmountSectionQuery(
    val bidNoticeId: Long,
    val bidClsfcNo: String?,
)

/** 공고 유형에 맞는 기초금액과 현재 수집 상태를 사용자에게 제공한다. */
fun interface BidNoticeBaseAmountSectionQueryUseCase {
    /**
     * 사용자 공개가 확정된 공고에서 요청 분류 범위의 기초금액을 조회한다.
     *
     * @param query 조회할 공고 ID와, 물품·용역 공고에서 선택한 분류번호가 있다면 그 값
     * @return 공고 유형에 맞는 기초금액 값과 제공·수집 상태
     * @throws MateException 공고가 없거나 삭제·미공개 상태이거나 선택 분류가 없는 경우
     */
    fun get(query: BidNoticeBaseAmountSectionQuery): BidNoticeBaseAmountSectionResult
}

/** 기초금액 값과 해당 값을 확인한 수집 상태를 구분해 전달한다. */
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
    /** 공고 전체 또는 한 분류에 대응하는 공식 금액과 각 값의 제공 여부다. */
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
