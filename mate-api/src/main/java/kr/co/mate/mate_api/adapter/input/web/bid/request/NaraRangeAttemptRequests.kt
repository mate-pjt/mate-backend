package kr.co.mate.mate_api.adapter.input.web.bid.request

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalCommand
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.annotation.JsonDeserialize
import java.util.UUID

/** 내부 claim 입력이다. ID는 JSON number가 아닌 양수 Long의 십진 문자열이며 원천 범위는 입력받지 않는다. */
data class NaraRangeAttemptClaimRequest(
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val requestId: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val targetId: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val dagRunId: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val claimKey: String,
) {
    /**
     * path와 본문의 문자열 identity를 손실 없이 application 입력으로 바꾼다.
     * @param attemptId path에 한 번만 제공된 양수 Long 십진 문자열이다.
     * @return 원천 계획 없이 기존 준비 identity만 가진 claim 입력이다.
     * @throws MateException 문자열 형식·Long 범위·DAG 길이·UUID 오류는 NRC001이다.
     */
    fun toCommand(attemptId: String): NaraRangeAttemptClaimCommand =
        NaraRangeAttemptClaimCommand(
            rangePositiveLong(requestId),
            rangePositiveLong(targetId),
            rangePositiveLong(attemptId),
            rangeDag(dagRunId),
            rangeUuid(claimKey),
        )
}

/** 갱신 입력도 문자열 sequence/key를 보존하며 JSON 숫자 coercion이나 순서 자동 추정을 하지 않는다. */
data class NaraRangeLeaseRenewalRequest(
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val requestId: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val targetId: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val dagRunId: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val claimKey: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val generation: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val renewalSequence: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val renewalKey: String,
) {
    /**
     * 마지막 또는 다음 논리 갱신의 identity를 그대로 전달한다.
     * @param attemptId path에 있는 실제 시도 ID이며 양수 Long 십진 문자열이다.
     * @return 최초 claim identity와 명시적인 양수 갱신 순서/key다.
     * @throws MateException 잘못된 문자열·범위·UUID는 NRC001이다. 0은 신규 갱신 입력으로 허용하지 않는다.
     */
    fun toCommand(attemptId: String): NaraRangeLeaseRenewalCommand =
        NaraRangeLeaseRenewalCommand(
            rangePositiveLong(requestId),
            rangePositiveLong(targetId),
            rangePositiveLong(attemptId),
            rangeDag(dagRunId),
            rangeUuid(claimKey),
            rangePositiveLong(generation),
            rangePositiveLong(renewalSequence),
            rangeUuid(renewalKey),
        )
}

/** JSON 문자열 토큰만 읽어 숫자·boolean의 조용한 문자열 변환을 막는다. */
internal class NaraRangeStrictStringDeserializer : ValueDeserializer<String>() {
    /**
     * HTTP identity의 문자열 표현을 그대로 유지한다.
     * @param parser 현재 요청 필드의 JSON 토큰이다.
     * @param context 문자열이 아닌 토큰을 HTTP 입력 오류로 보고하는 문맥이다.
     * @return 강제 변환 없는 문자열이다. 형식 검사는 요청 mapper에서 수행한다.
     */
    override fun deserialize(
        parser: JsonParser,
        context: DeserializationContext,
    ): String {
        if (parser.currentToken() != JsonToken.VALUE_STRING) return context.reportInputMismatch(String::class.java, "문자열만 허용됩니다.")
        return parser.valueAsString
    }
}

/** path/query/body에서 같은 양수 Long 표현만 허용하며 공백·부호·leading zero·overflow를 거절한다. */
internal fun rangePositiveLong(value: String?): Long {
    if (value == null || !value.matches(Regex("[1-9][0-9]{0,18}"))) invalidRangeInput()
    return value.toLongOrNull() ?: invalidRangeInput()
}

/** 서버 발급 DAG identity는 비어 있지 않은 250자 이하 문자열이다. trim으로 다른 identity를 만들지 않는다. */
private fun rangeDag(value: String): String = value.takeIf { it.isNotBlank() && it.length <= 250 } ?: invalidRangeInput()

/** UUID 축약형은 거절하고 표준 36자 표현만 원래 identity로 읽는다. */
internal fun rangeUuid(value: String): UUID {
    val parsed =
        try {
            UUID.fromString(value)
        } catch (_: IllegalArgumentException) {
            invalidRangeInput()
        }
    if (!parsed.toString().equals(value, ignoreCase = true)) invalidRangeInput()
    return parsed
}

private fun invalidRangeInput(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
