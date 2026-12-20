package kr.co.mate.mate_api.application.port.out.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountCollectionState
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 기초금액 section에 필요한 공고 state와 활성 공식 값을 읽는 조회 전용 port다. */
fun interface BidNoticeBaseAmountSectionQueryPort {
    fun findByBidNoticeId(bidNoticeId: Long): BidNoticeBaseAmountSectionReadModel?
}

/** 저장 identity 검산 전의 state, 최신 시도 facts와 공식 값 projection이다. */
data class BidNoticeBaseAmountSectionReadModel(
    val bidNoticeId: Long,
    val collectionState: BidNoticeBaseAmountCollectionState,
    val collectionFacts: BidNoticeSectionCollectionFacts,
    val values: List<Value>,
) {
    /** 내부 payload 식별자를 제외한 활성 공식 값 전체 필드다. */
    data class Value(
        val scope: String,
        val bidClsfcNo: String?,
        val baseAmount: BigDecimal,
        val evaluationBaseAmount: Long?,
        val pureConstructionCost: Long?,
        val availableAmount: Long?,
        val baseAmountOpenedAt: OffsetDateTime?,
        val sourceInputAt: OffsetDateTime,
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
