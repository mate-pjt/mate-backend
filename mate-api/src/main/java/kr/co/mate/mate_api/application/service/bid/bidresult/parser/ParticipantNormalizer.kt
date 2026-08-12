package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

/** 개찰완료 상세의 참여업체 한 행을 정규화한다. */
@Component
class ParticipantNormalizer(
    private val support: NaraBidResultNormalizerSupport,
) : NaraBidResultItemNormalizer {
    override val semanticGroup = BidNoticeResultSemanticGroup.PARTICIPANT

    override fun normalize(
        context: NaraBidResultItemNormalizationContext,
        itemIndex: Int,
        item: JsonNode,
    ): NaraBidResultNormalizedItem {
        support.requireOperationValue(item, NaraBidResultNormalizerSupport.RESULT_DIVISION_NAME, "개찰완료")
        return NaraBidResultParticipantItem(
            itemIndex = itemIndex,
            key = support.key(item),
            sourceVersionAt = support.version(context, item),
            openingRank = support.fieldReader.optionalText(item, OPENING_RANK, 7),
            businessNo = support.fieldReader.requiredText(item, BUSINESS_NO, 10),
            participantName = support.fieldReader.optionalText(item, PARTICIPANT_NAME, 200),
            ceoName = support.fieldReader.optionalText(item, CEO_NAME, 35),
            bidAmount = support.fieldReader.optionalNonNegativeDecimal(item, BID_AMOUNT),
            bidRate = support.fieldReader.optionalNonNegativeDecimal(item, BID_RATE),
            remark = support.fieldReader.optionalText(item, REMARK, 200),
            drawNumber1 = support.fieldReader.optionalNonNegativeInt(item, DRAW_NUMBER_1),
            drawNumber2 = support.fieldReader.optionalNonNegativeInt(item, DRAW_NUMBER_2),
            bidAt = support.fieldReader.optionalDateTime(item, BID_AT),
            bidPriceEvaluationValue = support.fieldReader.optionalNonNegativeDecimal(item, BID_PRICE_EVALUATION),
            technicalNatureEvaluationValue = support.fieldReader.optionalNonNegativeDecimal(item, TECHNICAL_NATURE_EVALUATION),
            technicalEvaluationValue = support.fieldReader.optionalNonNegativeDecimal(item, TECHNICAL_EVALUATION),
            totalEvaluationAmountValue = support.fieldReader.optionalNonNegativeDecimal(item, TOTAL_EVALUATION),
            rawItemJson = item,
        )
    }

    private companion object {
        const val OPENING_RANK = "opengRank"
        const val BUSINESS_NO = "prcbdrBizno"
        const val PARTICIPANT_NAME = "prcbdrNm"
        const val CEO_NAME = "prcbdrCeoNm"
        const val BID_AMOUNT = "bidprcAmt"
        const val BID_RATE = "bidprcrt"
        const val REMARK = "rmrk"
        const val DRAW_NUMBER_1 = "drwtNo1"
        const val DRAW_NUMBER_2 = "drwtNo2"
        const val BID_AT = "bidprcDt"
        const val BID_PRICE_EVALUATION = "bidPrceEvlVal"
        const val TECHNICAL_NATURE_EVALUATION = "techEvlNaturVal"
        const val TECHNICAL_EVALUATION = "techEvlVal"
        const val TOTAL_EVALUATION = "totalEvlAmtVal"
    }
}
