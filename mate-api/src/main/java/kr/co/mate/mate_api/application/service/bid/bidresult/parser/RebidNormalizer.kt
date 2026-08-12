package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

/** 공식 재입찰 상세 item과 다음 일정을 정규화한다. */
@Component
class RebidNormalizer(
    private val support: NaraBidResultNormalizerSupport,
) : NaraBidResultItemNormalizer {
    override val semanticGroup = BidNoticeResultSemanticGroup.REBID

    override fun normalize(
        context: NaraBidResultItemNormalizationContext,
        itemIndex: Int,
        item: JsonNode,
    ): NaraBidResultNormalizedItem {
        support.requireOperationValue(item, NaraBidResultNormalizerSupport.RESULT_DIVISION_NAME, "재입찰")
        return NaraBidResultRebidItem(
            itemIndex = itemIndex,
            key = support.key(item),
            sourceVersionAt = support.version(context, item),
            bidCloseAt = support.fieldReader.requiredDateTime(item, BID_CLOSE_AT),
            openAt = support.fieldReader.requiredDateTime(item, OPEN_AT),
            reason = support.fieldReader.optionalText(item, REBID_REASON, 200),
            jointSupplyAgreementCloseAt = support.fieldReader.optionalDateTime(item, JOINT_SUPPLY_CLOSE_AT),
            rawItemJson = item,
        )
    }

    private companion object {
        const val BID_CLOSE_AT = "bidClseDt"
        const val OPEN_AT = "opengDt"
        const val REBID_REASON = "rbidRsn"
        const val JOINT_SUPPLY_CLOSE_AT = "cmmnSpldmdAgrmntClseDt"
    }
}
