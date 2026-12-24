package kr.co.mate.mate_api.application.port.out.bid.baseamount.command

import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountIdentity
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 파싱이 끝난 기초금액 원문을 짧은 finalizer transaction에서 저장하기 위한 값이다. */
data class BidNoticeBaseAmountNormalizeCommand(
    val sourcePayloadId: Long,
    val sourceOperation: BidNoticeBaseAmountSourceOperation,
    val businessType: BidType,
    val requestScope: BidNoticeBaseAmountRequestScope,
    val targetBidNoticeId: Long?,
    val requestedBidNtceNo: String?,
    val requestedBidNtceOrd: String?,
    val itemCount: Int,
    val excludedItemCount: Int,
    val items: List<BidNoticeBaseAmountNormalizeItem>,
    val valueCandidates: List<BidNoticeBaseAmountNormalizeItem>,
    val completeSnapshot: BidNoticeBaseAmountCompleteSnapshotCandidate?,
    val failures: List<BidNoticeBaseAmountNormalizeFailure>,
    val candidates: List<BidNoticeAValueComponentCandidate>,
    val sourcePayloadFetchedAt: OffsetDateTime,
    val checkedAt: OffsetDateTime,
    val normalizedAt: OffsetDateTime,
    /** 첫 페이지에서 전체 건수를 다 받은 응답인지 여부. 다른 차수 행만 온 응답의 일정 전진 근거다. */
    val wholeFirstPage: Boolean = false,
)

/** payload item 한 건의 공고 식별자, 파싱 snapshot과 실패 보존용 원문이다. */
data class BidNoticeBaseAmountNormalizeItem(
    val itemIndex: Int,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val identity: BidNoticeBaseAmountIdentity,
    val baseAmountSnapshot: BidNoticeBaseAmountSnapshot?,
    val aValueSnapshot: BidNoticeAValueSnapshot?,
    val rawItemJson: JsonNode,
)

/** 완전 단건 응답에서 정상 관찰한 identity와 원문 증거를 전달하는 준비 결과다. */
data class BidNoticeBaseAmountCompleteSnapshotCandidate(
    val observedIdentities: Set<BidNoticeBaseAmountIdentity>,
    val fetchedAt: OffsetDateTime,
    val sourcePayloadId: Long,
    val normalItemCount: Int,
)

/** 나라장터 기초금액 응답에서 파싱한 NOTICE 또는 CLASSIFICATION 공식 값 snapshot이다. */
data class BidNoticeBaseAmountSnapshot(
    val sourceInputAt: OffsetDateTime,
    /** 기초금액(원). 단가계약 물품·용역은 소수(최대 넷째 자리)일 수 있다. */
    val baseAmount: BigDecimal,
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

/** A 적용 여부와 구성항목 및 출처 version을 함께 표현한 snapshot이다. */
data class BidNoticeAValueSnapshot(
    val sourceAt: OffsetDateTime,
    val openedAt: OffsetDateTime?,
    val isApplicable: Boolean?,
    val fingerprint: String,
    val expectedDefinitionIds: Set<Long>,
    val components: List<BidNoticeAValueComponentValue>,
    val isComplete: Boolean,
)

/** 정의된 A 구성항목 하나의 금액·포함 여부·원문 flag 값이다. */
data class BidNoticeAValueComponentValue(
    val definitionId: Long,
    val amount: Long?,
    val included: Boolean,
    val sourceFlagValue: String?,
)

/** 아직 정의되지 않은 A 금액 필드를 검토 대상으로 저장하기 위한 값이다. */
data class BidNoticeAValueComponentCandidate(
    val sourceAmountField: String,
    val itemIndex: Int,
    val firstSeenAt: OffsetDateTime,
)

/** item 단위 영구 실패의 식별자·오류·원문을 보존하는 값이다. */
data class BidNoticeBaseAmountNormalizeFailure(
    val itemIndex: Int,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val errorCode: String,
    val errorField: String?,
    val errorMessage: String,
    val rawItemJson: JsonNode,
)
