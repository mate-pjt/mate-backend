package kr.co.mate.mate_api.domain.bid.entity.baseamount

import java.math.BigDecimal
import java.time.OffsetDateTime

/** 한 기초금액 identity의 현재 공식 값과 source version·payload 출처를 표현한다. */
data class BidNoticeBaseAmountOfficialValue(
    val id: Long,
    val bidNoticeId: Long,
    val identity: BidNoticeBaseAmountIdentity,
    val baseAmount: Long,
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
    val sourcePayloadId: Long,
    val deletedAt: OffsetDateTime?,
)

/** 공고 ID와 NOTICE/CLASSIFICATION identity로 공식 값 row를 식별한다. */
data class BidNoticeBaseAmountOfficialValueKey(
    val bidNoticeId: Long,
    val identity: BidNoticeBaseAmountIdentity,
)
