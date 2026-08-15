package kr.co.mate.mate_api.global.common

import com.fasterxml.jackson.annotation.JsonInclude

/** 성공·실패 API 응답을 통일하고 선택 필드는 null일 때 JSON에서 제외한다. */
@JsonInclude(JsonInclude.Include.NON_NULL)
class CommonResponse<T> private constructor(
    val isSuccess: Boolean,
    val data: T?,
    val code: String?,
    val message: String?,
    val traceId: String?,
    val retryAfterSeconds: Long?,
) {
    companion object {
        /** payload가 있는 성공 응답을 만든다. */
        fun <T> success(data: T): CommonResponse<T> = CommonResponse(true, data, null, null, null, null)

        /** payload가 없는 성공 응답을 만든다. */
        fun success(): CommonResponse<Unit> = CommonResponse(true, null, null, null, null, null)

        /** 오류 코드와 추적 ID, 필요한 경우 재시도 대기시간을 담은 실패 응답을 만든다. */
        fun <T> fail(
            code: String,
            message: String,
            traceId: String?,
            retryAfterSeconds: Long? = null,
        ): CommonResponse<T> = CommonResponse(false, null, code, message, traceId, retryAfterSeconds)

        /** 최신 상태를 함께 돌려줘야 하는 optimistic conflict 응답을 만든다. */
        fun <T> failWithData(
            data: T,
            code: String,
            message: String,
            traceId: String?,
        ): CommonResponse<T> = CommonResponse(false, data, code, message, traceId, null)
    }
}
