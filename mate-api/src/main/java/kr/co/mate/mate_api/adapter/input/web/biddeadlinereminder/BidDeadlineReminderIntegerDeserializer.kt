package kr.co.mate.mate_api.adapter.input.web.biddeadlinereminder

import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.exc.MismatchedInputException

/** 이 API의 정수 필드에서 소수 절삭·문자열 변환을 막는다. 양수와 Int32 검증은 업무 계층에 남긴다. */
class BidDeadlineReminderIntegerDeserializer : ValueDeserializer<Long>() {
    /**
     * JSON 정수 토큰만 Long으로 읽는다.
     * @param parser 현재 요청 필드의 JSON 토큰
     * @param context 기존 JSON binding 실패 응답으로 연결할 역직렬화 문맥
     * @return 절삭이나 문자열 변환 없이 읽은 정수
     * @throws tools.jackson.core.JacksonException 소수·문자열 등 정수가 아니거나 Long 범위를 넘으면 binding 실패
     */
    override fun deserialize(
        parser: JsonParser,
        context: DeserializationContext,
    ): Long {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
            throw MismatchedInputException.from(context.parser, Long::class.javaObjectType, "정수 JSON 숫자만 허용됩니다.")
        }
        return parser.longValue
    }

    /**
     * 명시적 null과 누락값이 숫자 0으로 바뀌는 것을 막는다.
     * @param context 필수값 실패를 보고할 역직렬화 문맥. 누락값도 상위 getAbsentValue를 통해 이 경로를 사용한다.
     * @return 정상 반환하지 않는다.
     * @throws tools.jackson.core.JacksonException 필수 정수값이 없으면 binding 실패
     */
    override fun getNullValue(context: DeserializationContext): Long =
        throw MismatchedInputException.from(context.parser, Long::class.javaObjectType, "필수 정수값이 없습니다.")
}
