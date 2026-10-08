package kr.co.mate.mate_api.adapter.input.web.industry.request

import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import tools.jackson.databind.JsonNode

/** 완료 요청은 비음수 JSON 정수 하나만 받는다. force·baseline override·숫자 coercion은 없다. */
data class IndustryMasterSyncCompletionRequest(
    val expectedRunRevision: Long,
) {
    companion object {
        /**
         * 권한 검사 뒤 완료 body의 정확한 key와 정수 범위를 확인한다.
         * @param body HTTP JSON 객체
         * @return 손실 없는 Long 변경 번호
         * @throws MateException unknown key·누락·null·문자열·소수·boolean·음수·overflow는 I004
         */
        fun fromJson(body: JsonNode): IndustryMasterSyncCompletionRequest {
            val revision = body.path("expectedRunRevision")
            if (!body.isObject ||
                body.properties().map { it.key }.toSet() != setOf("expectedRunRevision") ||
                !revision.isIntegralNumber ||
                !revision.canConvertToLong() ||
                revision.longValue() < 0
            ) {
                throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
            }
            return IndustryMasterSyncCompletionRequest(revision.longValue())
        }
    }
}
