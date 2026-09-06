package kr.co.mate.mate_api.adapter.input.web.biddeadlinereminder

import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderUnit
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.exc.MismatchedInputException

/** 단위는 이름으로만 받으며 enum 순번 숫자가 단위로 변환되지 않게 한다. */
class BidDeadlineReminderUnitDeserializer : ValueDeserializer<BidDeadlineReminderUnit>() {
    /**
     * DAY, HOUR, MINUTE 문자열만 단위로 읽는다.
     * @param parser 현재 단위 필드의 JSON 토큰
     * @param context 기존 JSON binding 실패 응답으로 연결할 역직렬화 문맥
     * @return 요청에 명시한 시간 단위
     * @throws tools.jackson.core.JacksonException 문자열이 아니거나 지원하지 않는 단위이면 binding 실패
     */
    override fun deserialize(
        parser: JsonParser,
        context: DeserializationContext,
    ): BidDeadlineReminderUnit {
        if (parser.currentToken() != JsonToken.VALUE_STRING) {
            throw MismatchedInputException.from(context.parser, BidDeadlineReminderUnit::class.java, "단위는 DAY, HOUR, MINUTE 문자열이어야 합니다.")
        }
        return BidDeadlineReminderUnit.entries.firstOrNull { it.name == parser.string }
            ?: throw MismatchedInputException.from(context.parser, BidDeadlineReminderUnit::class.java, "지원하지 않는 마감 알림 단위입니다.")
    }
}
