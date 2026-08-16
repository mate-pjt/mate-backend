package kr.co.mate.mate_api.domain.bid.entity

import kr.co.mate.mate_api.domain.common.vo.Money
import java.time.LocalDateTime

/** 공고 금액 화면에 필요한 나라장터 공식 금액과 예정가격 결정방법이다. */
data class BidNoticeAmountMetadata(
    val budgetAmount: Money? = null,
    val estimatedPrice: Money? = null,
    val vatAmount: Money? = null,
    val priceDecisionMethodName: String? = null,
)

/** 입찰 절차 화면에 필요한 나라장터 공식 절차 메타데이터다. */
data class BidNoticeProcedureMetadata(
    val referenceNumber: String? = null,
    val successfulBidMethodStandard: String? = null,
    val internationalBid: Boolean? = null,
    val rebidAllowed: Boolean? = null,
    val bidSecurityCreditorName: String? = null,
)

/** 업무 유형별 적용성이 다른 참가자격 공식 메타데이터다. */
data class BidNoticeEligibilityMetadata(
    val performanceCompetition: Boolean? = null,
    val manufacturingRestrictionRequired: Boolean? = null,
    val mutualMarketEntryAllowed: Boolean? = null,
)

/** 일반 공동수급 정보와 별도 지역의무공동도급 원천 규칙을 함께 보존한다. */
data class BidNoticeJointSupplyMetadata(
    val methodCode: String? = null,
    val methodName: String? = null,
    val agreementReceiptMethod: String? = null,
    val agreementDeadlineAt: LocalDateTime? = null,
    val regionalMandatoryRule: RegionalMandatoryJointContractRule? = null,
)

/** 공사 공고의 지역의무공동도급 원천 Y/N을 손실 없이 표현한다. */
enum class RegionalMandatoryJointContractRule {
    APPLICABLE,
    REFER_TO_NOTICE,
}
