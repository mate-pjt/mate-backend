package kr.co.mate.mate_api.adapter.input.web.company.request

import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.ValueDeserializer

/** JSON 문자열 enum만 허용하고 숫자·boolean·객체 coercion과 알 수 없는 값을 거부한다. */
class StrictPreferredBidNoticeAmountRangeDeserializer : ValueDeserializer<PreferredBidNoticeAmountRange>() {
    override fun deserialize(
        parser: JsonParser,
        context: DeserializationContext,
    ): PreferredBidNoticeAmountRange {
        if (parser.currentToken() != JsonToken.VALUE_STRING) {
            return context.reportInputMismatch(
                PreferredBidNoticeAmountRange::class.java,
                "희망 입찰공고 금액대는 문자열 enum만 허용됩니다.",
            )
        }
        return try {
            PreferredBidNoticeAmountRange.valueOf(parser.valueAsString)
        } catch (_: IllegalArgumentException) {
            context.reportInputMismatch(
                PreferredBidNoticeAmountRange::class.java,
                "지원하지 않는 희망 입찰공고 금액대입니다.",
            )
        }
    }
}
