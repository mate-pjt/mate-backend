package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

interface NaraBidResultItemNormalizer {
    val semanticGroup: BidNoticeResultSemanticGroup

    fun normalize(
        context: NaraBidResultItemNormalizationContext,
        itemIndex: Int,
        item: JsonNode,
    ): NaraBidResultNormalizedItem
}

data class NaraBidResultItemNormalizationContext(
    val sourceOperation: BidNoticeResultSourceOperation,
    val businessType: BidType,
    val requestScope: BidNoticeResultRequestScope,
    val fetchedAt: OffsetDateTime,
)

/** 여섯 normalizer가 공통 key와 operation discriminator를 같은 규칙으로 읽게 한다. */
@Component
class NaraBidResultNormalizerSupport(
    val fieldReader: NaraBidResultFieldReader,
    private val versionSelector: BidNoticeResultSourceVersionSelector,
) {
    fun key(item: JsonNode): BidNoticeResultSourceKey {
        val rebidNo = fieldReader.requiredText(item, REBID_NO, 3)
        if (!rebidNo.matches(REBID_NO_PATTERN)) {
            throw NaraBidResultItemParseException(
                NaraBidResultParseErrorCode.INVALID_NUMBER,
                REBID_NO,
                "$REBID_NO 값은 3자리 숫자여야 합니다.",
            )
        }
        return BidNoticeResultSourceKey(
            bidNoticeNo = fieldReader.requiredText(item, BID_NOTICE_NO, 40),
            bidNoticeOrder = fieldReader.requiredText(item, BID_NOTICE_ORDER, 3),
            bidClassificationNo = fieldReader.requiredText(item, BID_CLASSIFICATION_NO, 5),
            rebidNo = rebidNo,
        )
    }

    fun version(
        context: NaraBidResultItemNormalizationContext,
        item: JsonNode,
    ): OffsetDateTime = versionSelector.select(context.sourceOperation, item, context.fetchedAt)

    fun requireOperationValue(
        item: JsonNode,
        field: String,
        expected: String,
    ) {
        val actual = fieldReader.requiredText(item, field, 30)
        if (actual != expected) {
            throw NaraBidResultItemParseException(
                NaraBidResultParseErrorCode.UNEXPECTED_OPERATION_VALUE,
                field,
                "$field 값이 operation과 다릅니다. expected=$expected, actual=$actual",
            )
        }
    }

    companion object {
        const val BID_NOTICE_NO = "bidNtceNo"
        const val BID_NOTICE_ORDER = "bidNtceOrd"
        const val BID_CLASSIFICATION_NO = "bidClsfcNo"
        const val REBID_NO = "rbidNo"
        const val RESULT_DIVISION_NAME = "opengRsltDivNm"
        private val REBID_NO_PATTERN = Regex("^[0-9]{3}$")
    }
}
