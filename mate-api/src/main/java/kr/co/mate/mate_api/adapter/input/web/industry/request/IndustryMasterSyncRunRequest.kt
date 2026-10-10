package kr.co.mate.mate_api.adapter.input.web.industry.request

import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunCommand
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import tools.jackson.databind.JsonNode

/** 등록 body의 정확한 필드/정수 형식만 허용한다. 전역 Jackson coercion/unknown-field 설정은 바꾸지 않는다. */
data class IndustryMasterSyncRunRequest(
    val producerRunKey: String,
    val scope: String,
    val firstPageNo: Int,
    val numOfRows: Int,
    val source: String,
    val operation: String,
    val requestParams: JsonNode,
) {
    /**
     * 형식 검증된 등록 값을 transport-independent 요청으로 옮긴다.
     * @return 고정 FULL 조건 검증을 위한 application command
     */
    fun toCommand(): IndustryMasterSyncRunCommand =
        IndustryMasterSyncRunCommand(producerRunKey, scope, firstPageNo, numOfRows, source, operation, requestParams)

    companion object {
        /**
         * unknown key와 문자열/boolean/실수 숫자 coercion을 거절한다.
         * @param body HTTP JSON 객체
         * @return 정확한 등록 형식. 값 의미는 use case가 검증한다.
         * @throws MateException 잘못된 형식은 안전한 I004
         */
        fun fromJson(body: JsonNode): IndustryMasterSyncRunRequest {
            fun invalid(): Nothing = throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
            if (!body.isObject ||
                body.properties().map { it.key }.toSet() !=
                setOf("producerRunKey", "scope", "firstPageNo", "numOfRows", "source", "operation", "requestParams")
            ) {
                invalid()
            }

            fun text(name: String): String = body.path(name).takeIf { it.isString }?.stringValue() ?: invalid()

            fun integer(name: String): Int = body.path(name).takeIf { it.isIntegralNumber && it.canConvertToInt() }?.intValue() ?: invalid()
            if (!body.path("requestParams").isObject) invalid()
            return IndustryMasterSyncRunRequest(
                text("producerRunKey"),
                text("scope"),
                integer("firstPageNo"),
                integer("numOfRows"),
                text("source"),
                text("operation"),
                body.path("requestParams"),
            )
        }
    }
}
