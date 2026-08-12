package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

/** 공식 유찰 상세 item을 정규화한다. */
@Component
class FailingNormalizer(
    private val support: NaraBidResultNormalizerSupport,
) : NaraBidResultItemNormalizer {
    override val semanticGroup = BidNoticeResultSemanticGroup.FAILING

    override fun normalize(
        context: NaraBidResultItemNormalizationContext,
        itemIndex: Int,
        item: JsonNode,
    ): NaraBidResultNormalizedItem {
        support.requireOperationValue(item, NaraBidResultNormalizerSupport.RESULT_DIVISION_NAME, "유찰")
        return NaraBidResultFailingItem(
            itemIndex = itemIndex,
            key = support.key(item),
            sourceVersionAt = support.version(context, item),
            reason = support.fieldReader.optionalText(item, FAILING_REASON, 200),
            rawItemJson = item,
        )
    }

    private companion object {
        const val FAILING_REASON = "nobidRsn"
    }
}
