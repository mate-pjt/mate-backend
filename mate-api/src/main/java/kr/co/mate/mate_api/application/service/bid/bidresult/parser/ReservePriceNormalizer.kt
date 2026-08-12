package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

/** 복수예비가격 후보와 실행 공통값을 함께 정규화한다. */
@Component
class ReservePriceNormalizer(
    private val support: NaraBidResultNormalizerSupport,
) : NaraBidResultItemNormalizer {
    override val semanticGroup = BidNoticeResultSemanticGroup.RESERVE_PRICE

    override fun normalize(
        context: NaraBidResultItemNormalizationContext,
        itemIndex: Int,
        item: JsonNode,
    ): NaraBidResultNormalizedItem {
        val declaredCount = support.fieldReader.optionalNonNegativeInt(item, DECLARED_COUNT)
        if (declaredCount != null && declaredCount !in 0..15) {
            throw NaraBidResultItemParseException(
                NaraBidResultParseErrorCode.INVALID_NUMBER,
                DECLARED_COUNT,
                "totRsrvtnPrceNum 값은 0..15여야 합니다.",
            )
        }
        val sequenceNo = support.fieldReader.optionalNonNegativeInt(item, SEQUENCE_NO)
        if (sequenceNo != null && sequenceNo !in 1..15) {
            throw NaraBidResultItemParseException(
                NaraBidResultParseErrorCode.INVALID_NUMBER,
                SEQUENCE_NO,
                "compnoRsrvtnPrceSno 값은 1..15여야 합니다.",
            )
        }
        val candidatePrice = support.fieldReader.optionalNonNegativeDecimal(item, CANDIDATE_PRICE)
        if ((sequenceNo == null) != (candidatePrice == null)) {
            throw NaraBidResultItemParseException(
                NaraBidResultParseErrorCode.INVALID_FIELD_PAIR,
                SEQUENCE_NO,
                "compnoRsrvtnPrceSno와 bsisPlnprc는 함께 제공되어야 합니다.",
            )
        }
        return NaraBidResultReservePriceItem(
            itemIndex = itemIndex,
            key = support.key(item),
            sourceVersionAt = support.version(context, item),
            plannedPrice = support.fieldReader.optionalNonNegativeDecimal(item, PLANNED_PRICE),
            baseAmount = support.fieldReader.optionalNonNegativeDecimal(item, BASE_AMOUNT),
            declaredReservePriceCount = declaredCount,
            candidate =
                sequenceNo?.let {
                    NaraBidResultReservePriceCandidate(
                        sequenceNo = it,
                        price = requireNotNull(candidatePrice),
                    )
                },
            selected = support.fieldReader.requiredYn(item, SELECTED),
            drawCount = support.fieldReader.optionalNonNegativeInt(item, DRAW_COUNT),
            winnerSelectionBasis = support.fieldReader.optionalText(item, WINNER_SELECTION_BASIS, 200),
            openedAt = support.fieldReader.optionalDateTime(item, OPENED_AT),
            baseAmountUpperCount = support.fieldReader.optionalNonNegativeInt(item, BASE_AMOUNT_UPPER_COUNT),
            writtenAt = support.fieldReader.optionalDateTime(item, WRITTEN_AT),
            plannedPricePureConstructionCost = support.fieldReader.optionalNonNegativeDecimal(item, PURE_CONSTRUCTION_COST),
            rawItemJson = item,
        )
    }

    private companion object {
        const val PLANNED_PRICE = "plnprc"
        const val BASE_AMOUNT = "bssamt"
        const val DECLARED_COUNT = "totRsrvtnPrceNum"
        const val SEQUENCE_NO = "compnoRsrvtnPrceSno"
        const val CANDIDATE_PRICE = "bsisPlnprc"
        const val SELECTED = "drwtYn"
        const val DRAW_COUNT = "drwtNum"
        const val WINNER_SELECTION_BASIS = "bidwinrSlctnAplBssCntnts"
        const val OPENED_AT = "rlOpengDt"
        const val BASE_AMOUNT_UPPER_COUNT = "bssamtBssUpNum"
        const val WRITTEN_AT = "compnoRsrvtnPrceMkngDt"
        const val PURE_CONSTRUCTION_COST = "PrearngPrcePurcnstcst"
    }
}
