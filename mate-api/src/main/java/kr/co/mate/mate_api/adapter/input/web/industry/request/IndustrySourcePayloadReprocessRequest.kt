package kr.co.mate.mate_api.adapter.input.web.industry.request

import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import tools.jackson.databind.JsonNode
import java.util.UUID

/** 복구 body는 두 필드만 허용한다. 문자열/실수/boolean을 정수로 coercion하지 않는다. */
data class IndustrySourcePayloadReprocessRequest(
    val reprocessKey: UUID,
    val expectedProcessingJobId: Long,
) {
    companion object {
        /**
         * 복구 JSON의 정확한 키와 정수/UUID 형식을 확인한다.
         * @param node HTTP body
         * @return 검증된 요청
         * @throws MateException 누락·추가 키나 잘못된 값은 I004다.
         */
        fun fromJson(node: JsonNode): IndustrySourcePayloadReprocessRequest {
            if (!node.isObject || node.properties().map { it.key }.toSet() != setOf("reprocessKey", "expectedProcessingJobId")) invalid()
            val job = node.path("expectedProcessingJobId")
            val key = node.path("reprocessKey")
            if (!job.isIntegralNumber || !job.canConvertToLong() || job.longValue() <= 0 || !key.isString) invalid()
            val uuid =
                try {
                    UUID.fromString(key.stringValue())
                } catch (_: IllegalArgumentException) {
                    invalid()
                }
            if (!uuid.toString().equals(key.stringValue(), ignoreCase=true)) invalid()
            return IndustrySourcePayloadReprocessRequest(uuid, job.longValue())
        }

        private fun invalid(): Nothing = throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
    }
}
