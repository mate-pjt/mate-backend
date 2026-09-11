package kr.co.mate.mate_api.adapter.input.web.adminnotification

import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.exc.MismatchedInputException

/** 내용 JSON이 숫자/boolean에서 문자열로 변환되는 것을 막는다. null은 nullable 필드에서만 허용한다. */
class AdminNotificationStringDeserializer : ValueDeserializer<String>() {
    /**
     * 문자열 토큰만 읽는다.
     * @param parser 현재 JSON 값
     * @param context 공통 C001 응답에 연결할 binding 문맥
     * @return 변환하지 않은 원문 문자열
     * @throws tools.jackson.core.JacksonException 문자열이 아닌 경우
     */
    override fun deserialize(
        parser: JsonParser,
        context: DeserializationContext,
    ): String {
        if (parser.currentToken() != JsonToken.VALUE_STRING) {
            throw MismatchedInputException.from(context.parser, String::class.java, "문자열 JSON 값이 필요합니다.")
        }
        return parser.string
    }
}

/** 선택적 ID도 소수 절삭이나 문자열 숫자 변환 없이 읽는다. */
class AdminNotificationNullableLongDeserializer : ValueDeserializer<Long>() {
    /**
     * 선택 ID의 정수 토큰을 읽는다.
     * @param parser 현재 JSON 값
     * @param context 공통 binding 실패 문맥
     * @return Long 범위의 정수
     * @throws tools.jackson.core.JacksonException 정수 토큰이 아니거나 Long 범위 초과인 경우
     */
    override fun deserialize(
        parser: JsonParser,
        context: DeserializationContext,
    ): Long {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
            throw MismatchedInputException.from(context.parser, Long::class.javaObjectType, "정수 JSON 값이 필요합니다.")
        }
        return parser.longValue
    }
}

/** 필수 버전은 null/누락을 0으로 대체하지 않고 binding 실패로 처리한다. */
class AdminNotificationRequiredLongDeserializer : ValueDeserializer<Long>() {
    /**
     * 필수 정수 토큰을 읽는다.
     * @param parser 현재 JSON 값
     * @param context 공통 binding 실패 문맥
     * @return Long 범위의 정수
     * @throws tools.jackson.core.JacksonException 정수 토큰이 아니거나 범위를 초과하는 경우
     */
    override fun deserialize(
        parser: JsonParser,
        context: DeserializationContext,
    ): Long {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
            throw MismatchedInputException.from(context.parser, Long::class.javaObjectType, "정수 JSON 값이 필요합니다.")
        }
        return parser.longValue
    }

    /**
     * 필수 버전의 누락/null을 차단한다.
     * @param context 누락값 binding 문맥
     * @return 정상 반환하지 않는다.
     * @throws tools.jackson.core.JacksonException 필수 정수가 없을 때
     */
    override fun getNullValue(context: DeserializationContext): Long =
        throw MismatchedInputException.from(context.parser, Long::class.javaObjectType, "필수 정수값이 없습니다.")
}

/** 대상 방식은 enum 이름으로만 받으며 순번 숫자를 허용하지 않는다. */
class AdminNotificationTargetTypeDeserializer : ValueDeserializer<AdminNotificationTargetType>() {
    /**
     * 대상 방식 문자열을 읽는다.
     * @param parser 현재 JSON 값
     * @param context 공통 binding 실패 문맥
     * @return 명시한 대상 방식
     * @throws tools.jackson.core.JacksonException 문자열이 아니거나 알려진 이름이 아닌 경우
     */
    override fun deserialize(
        parser: JsonParser,
        context: DeserializationContext,
    ): AdminNotificationTargetType {
        if (parser.currentToken() != JsonToken.VALUE_STRING) {
            throw MismatchedInputException.from(context.parser, AdminNotificationTargetType::class.java, "대상 방식 문자열이 필요합니다.")
        }
        return AdminNotificationTargetType.entries.firstOrNull { it.name == parser.string }
            ?: throw MismatchedInputException.from(context.parser, AdminNotificationTargetType::class.java, "지원하지 않는 대상 방식입니다.")
    }
}
