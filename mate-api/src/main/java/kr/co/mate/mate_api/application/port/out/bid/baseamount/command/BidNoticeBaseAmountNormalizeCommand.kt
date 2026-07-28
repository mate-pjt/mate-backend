package kr.co.mate.mate_api.application.port.out.bid.baseamount.command

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 파싱이 끝난 기초금액 원문을 짧은 finalizer transaction에서 저장하기 위한 값이다. */
data class BidNoticeBaseAmountNormalizeCommand(
    val sourcePayloadId: Long,
    val sourceOperation: BidNoticeBaseAmountSourceOperation,
    val requestScope: BidNoticeBaseAmountRequestScope,
    val targetBidNoticeId: Long?,
    val requestedBidNtceNo: String?,
    val requestedBidNtceOrd: String?,
    val itemCount: Int,
    val excludedItemCount: Int,
    val items: List<BidNoticeBaseAmountNormalizeItem>,
    val failures: List<BidNoticeBaseAmountNormalizeFailure>,
    val candidates: List<BidNoticeAValueComponentCandidate>,
    val checkedAt: OffsetDateTime,
    val normalizedAt: OffsetDateTime,
)

data class BidNoticeBaseAmountNormalizeItem(
    val itemIndex: Int,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val bidClassificationNo: String?,
    val baseAmountSnapshot: BidNoticeBaseAmountSnapshot?,
    val aValueSnapshot: BidNoticeAValueSnapshot?,
    val rawItemJson: JsonNode,
)

data class BidNoticeBaseAmountSnapshot(
    val sourceInputAt: OffsetDateTime,
    val baseAmount: Long,
    val evaluationBaseAmount: Long?,
    val pureConstructionCost: Long?,
    val availableAmount: Long?,
    val baseAmountOpenedAt: OffsetDateTime?,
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

data class BidNoticeAValueSnapshot(
    val sourceAt: OffsetDateTime,
    val openedAt: OffsetDateTime?,
    val isApplicable: Boolean?,
    val fingerprint: String,
    val expectedDefinitionIds: Set<Long>,
    val components: List<BidNoticeAValueComponentValue>,
    val isComplete: Boolean,
)

data class BidNoticeAValueComponentValue(
    val definitionId: Long,
    val amount: Long?,
    val included: Boolean,
    val sourceFlagValue: String?,
)

data class BidNoticeAValueComponentCandidate(
    val sourceAmountField: String,
    val itemIndex: Int,
    val firstSeenAt: OffsetDateTime,
)

data class BidNoticeBaseAmountNormalizeFailure(
    val itemIndex: Int,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val errorCode: String,
    val errorField: String?,
    val errorMessage: String,
    val rawItemJson: JsonNode,
)
