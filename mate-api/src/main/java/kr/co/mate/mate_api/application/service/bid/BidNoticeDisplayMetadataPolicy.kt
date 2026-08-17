package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeJointSupplyAgreementReceiptType
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeMetadataAvailability
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeRegionalMandatoryStatus
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BooleanMetadata
import kr.co.mate.mate_api.domain.bid.entity.RegionalMandatoryJointContractRule
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 저장된 nullable 공식 값을 상세 화면의 표시 상태와 파생값으로 변환한다. */
internal object BidNoticeDisplayMetadataPolicy {
    fun booleanMetadata(
        value: Boolean?,
        applicable: Boolean,
    ): BooleanMetadata {
        if (!applicable && value != null) invariantViolation("비적용 공고 메타데이터에 값이 존재합니다.")
        return when {
            !applicable -> BooleanMetadata(null, BidNoticeMetadataAvailability.NOT_APPLICABLE)
            value == null -> BooleanMetadata(null, BidNoticeMetadataAvailability.NOT_PROVIDED)
            else -> BooleanMetadata(value, BidNoticeMetadataAvailability.PROVIDED)
        }
    }

    fun projectAmount(
        estimatedPrice: Money?,
        vatAmount: Money?,
    ): Money? {
        if (estimatedPrice == null || vatAmount == null) return null
        return try {
            Money.wons(Math.addExact(estimatedPrice.longValue(), vatAmount.longValue()))
        } catch (_: ArithmeticException) {
            invariantViolation("추정가격과 부가가치세 합계가 Long 범위를 벗어났습니다.")
        }
    }

    fun projectAmountAvailability(
        estimatedPrice: Money?,
        vatAmount: Money?,
    ): BidNoticeValueAvailability = projectAmountAvailability(estimatedPrice != null, vatAmount != null)

    fun projectAmountAvailability(
        hasEstimatedPrice: Boolean,
        hasVatAmount: Boolean,
    ): BidNoticeValueAvailability =
        if (hasEstimatedPrice && hasVatAmount) {
            BidNoticeValueAvailability.PROVIDED
        } else {
            BidNoticeValueAvailability.INCOMPLETE_INPUT
        }

    fun pureConstructionCostAvailability(
        bidType: BidType,
        collectionStatus: BidNoticeSectionCollectionStatus,
        pureConstructionCost: Money?,
    ): BidNoticeValueAvailability = pureConstructionCostAvailability(bidType, collectionStatus, pureConstructionCost != null)

    fun pureConstructionCostAvailability(
        bidType: BidType,
        collectionStatus: BidNoticeSectionCollectionStatus,
        hasPureConstructionCost: Boolean,
    ): BidNoticeValueAvailability =
        when {
            bidType != BidType.CONSTRUCTION -> BidNoticeValueAvailability.NOT_APPLICABLE
            hasPureConstructionCost -> BidNoticeValueAvailability.PROVIDED
            collectionStatus == BidNoticeSectionCollectionStatus.SUCCEEDED -> BidNoticeValueAvailability.SOURCE_NOT_PROVIDED
            else -> BidNoticeValueAvailability.NOT_EVALUATED
        }

    fun agreementReceiptType(value: String?): BidNoticeJointSupplyAgreementReceiptType =
        when (value) {
            null -> BidNoticeJointSupplyAgreementReceiptType.NOT_PROVIDED
            "전자", "전자문서" -> BidNoticeJointSupplyAgreementReceiptType.ELECTRONIC
            "수기" -> BidNoticeJointSupplyAgreementReceiptType.MANUAL
            "없음" -> BidNoticeJointSupplyAgreementReceiptType.NOT_REQUIRED
            "공고서참고", "공고서참조" -> BidNoticeJointSupplyAgreementReceiptType.REFER_TO_NOTICE
            else -> BidNoticeJointSupplyAgreementReceiptType.OTHER
        }

    fun agreementDeadlineAvailability(
        hasDeadline: Boolean,
        receiptType: BidNoticeJointSupplyAgreementReceiptType,
    ): BidNoticeMetadataAvailability =
        when {
            hasDeadline -> BidNoticeMetadataAvailability.PROVIDED
            receiptType == BidNoticeJointSupplyAgreementReceiptType.NOT_REQUIRED -> BidNoticeMetadataAvailability.NOT_APPLICABLE
            else -> BidNoticeMetadataAvailability.NOT_PROVIDED
        }

    fun regionalMandatoryStatus(
        bidType: BidType,
        rule: RegionalMandatoryJointContractRule?,
    ): BidNoticeRegionalMandatoryStatus {
        if (bidType != BidType.CONSTRUCTION) {
            if (rule != null) invariantViolation("비공사 공고에 지역의무공동도급 규칙이 존재합니다.")
            return BidNoticeRegionalMandatoryStatus.NOT_APPLICABLE
        }
        return when (rule) {
            RegionalMandatoryJointContractRule.APPLICABLE -> BidNoticeRegionalMandatoryStatus.APPLICABLE
            RegionalMandatoryJointContractRule.REFER_TO_NOTICE -> BidNoticeRegionalMandatoryStatus.REFER_TO_NOTICE
            null -> BidNoticeRegionalMandatoryStatus.NOT_PROVIDED
        }
    }

    private fun invariantViolation(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
