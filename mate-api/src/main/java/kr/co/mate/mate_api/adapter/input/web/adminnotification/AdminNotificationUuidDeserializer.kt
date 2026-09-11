package kr.co.mate.mate_api.adapter.input.web.adminnotification

import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.exc.MismatchedInputException
import java.util.UUID

/** UUID의 8-4-4-4-12 표기만 받아 대소문자를 동일한 UUID 값으로 binding한다. */
class AdminNotificationUuidDeserializer : ValueDeserializer<UUID>() {
    private val syntax = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

    /**
     * 필수 UUID 문자열을 읽는다.
     * @param parser 현재 JSON 값
     * @param context C001 binding 실패에 사용할 문맥
     * @return 대소문자 차이를 제거한 UUID 값
     * @throws tools.jackson.core.JacksonException 문자열이 아니거나 UUID 형식이 잘못된 경우. 원문은 메시지에 넣지 않는다.
     */
    override fun deserialize(
        parser: JsonParser,
        context: DeserializationContext,
    ): UUID {
        if (parser.currentToken() != JsonToken.VALUE_STRING || !syntax.matches(parser.string)) {
            throw MismatchedInputException.from(context.parser, UUID::class.java, "UUID 문자열이 필요합니다.")
        }
        return UUID.fromString(parser.string)
    }

    /**
     * 누락/null 요청 키를 거부한다.
     * @param context 누락값 binding 문맥
     * @return 정상 반환하지 않는다.
     * @throws tools.jackson.core.JacksonException 필수 UUID 부재
     */
    override fun getNullValue(context: DeserializationContext): UUID =
        throw MismatchedInputException.from(context.parser, UUID::class.java, "필수 UUID가 없습니다.")
}
