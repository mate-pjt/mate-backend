package kr.co.mate.mate_api.adapter.input.web.matchedbidemail

import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.exc.MismatchedInputException

/** 수신 선택은 명시적 JSON true/false만 허용하여 잘못된 입력이 OFF로 처리되지 않게 한다. */
class MatchedBidEmailBooleanDeserializer : ValueDeserializer<Boolean>() {
    /**
     * 수신 선택 필드의 JSON 토큰을 읽는다.
     * @param parser 현재 수신 선택값을 가리키는 JSON 입력
     * @param context 기존 C001 응답으로 binding 실패를 전달할 문맥
     * @return true는 ON, false는 OFF이며 문자열·숫자에서 변환하지 않는다.
     * @throws tools.jackson.core.JacksonException boolean 이외의 토큰이면 입력 오류
     */
    override fun deserialize(
        parser: JsonParser,
        context: DeserializationContext,
    ): Boolean =
        when (parser.currentToken()) {
            JsonToken.VALUE_TRUE -> true
            JsonToken.VALUE_FALSE -> false
            else -> throw MismatchedInputException.from(parser, Boolean::class.javaObjectType, "boolean JSON 값만 허용됩니다.")
        }

    /**
     * null과 누락이 기본 false로 해석되지 않게 거부한다. 누락은 상위 getAbsentValue도 이 경로를 사용한다.
     * @param context 필수 입력 실패를 기존 JSON 오류 처리에 연결할 문맥
     * @return 정상 반환하지 않는다.
     * @throws tools.jackson.core.JacksonException 수신 선택값이 없으면 입력 오류
     */
    override fun getNullValue(context: DeserializationContext): Boolean =
        throw MismatchedInputException.from(context.parser, Boolean::class.javaObjectType, "필수 boolean 값이 없습니다.")
}
