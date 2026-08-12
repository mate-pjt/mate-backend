package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

/** 물품·공사·용역 최종 낙찰자 item을 정규화한다. */
@Component
class FinalAwardNormalizer(
    private val support: NaraBidResultNormalizerSupport,
) : NaraBidResultItemNormalizer {
    override val semanticGroup = BidNoticeResultSemanticGroup.FINAL_AWARD

    override fun normalize(
        context: NaraBidResultItemNormalizationContext,
        itemIndex: Int,
        item: JsonNode,
    ): NaraBidResultNormalizedItem =
        NaraBidResultFinalAwardItem(
            itemIndex = itemIndex,
            key = support.key(item),
            sourceVersionAt = support.version(context, item),
            participantCount = support.fieldReader.optionalNonNegativeInt(item, PARTICIPANT_COUNT),
            winnerName = support.fieldReader.requiredText(item, WINNER_NAME, 200),
            winnerBusinessNo = support.fieldReader.requiredText(item, WINNER_BUSINESS_NO, 10),
            winnerCeoName = support.fieldReader.optionalText(item, WINNER_CEO_NAME, 35),
            winnerAddress = support.fieldReader.optionalText(item, WINNER_ADDRESS, 200),
            winnerPhone = support.fieldReader.optionalText(item, WINNER_PHONE, 25),
            successfulBidAmount = support.fieldReader.optionalNonNegativeDecimal(item, SUCCESSFUL_BID_AMOUNT),
            successfulBidRate = support.fieldReader.optionalNonNegativeDecimal(item, SUCCESSFUL_BID_RATE),
            openedAt = support.fieldReader.optionalDateTime(item, OPENED_AT),
            successfulBidDate = support.fieldReader.optionalDate(item, SUCCESSFUL_BID_DATE),
            successfulBidOfficer = support.fieldReader.optionalText(item, SUCCESSFUL_BID_OFFICER, 35),
            rawItemJson = item,
        )

    private companion object {
        const val PARTICIPANT_COUNT = "prtcptCnum"
        const val WINNER_NAME = "bidwinnrNm"
        const val WINNER_BUSINESS_NO = "bidwinnrBizno"
        const val WINNER_CEO_NAME = "bidwinnrCeoNm"
        const val WINNER_ADDRESS = "bidwinnrAdrs"
        const val WINNER_PHONE = "bidwinnrTelNo"
        const val SUCCESSFUL_BID_AMOUNT = "sucsfbidAmt"
        const val SUCCESSFUL_BID_RATE = "sucsfbidRate"
        const val OPENED_AT = "rlOpengDt"
        const val SUCCESSFUL_BID_DATE = "fnlSucsfDate"
        const val SUCCESSFUL_BID_OFFICER = "fnlSucsfCorpOfcl"
    }
}
