package kr.co.mate.mate_api.global.common

import com.fasterxml.jackson.annotation.JsonInclude

@JsonInclude(JsonInclude.Include.NON_NULL)
class CommonResponse<T> private constructor(
    val isSuccess: Boolean,
    val data: T?,
    val code: String?,
    val message: String?,
    val traceId: String?,
) {
    companion object {
        fun <T> success(data: T): CommonResponse<T> = CommonResponse(true, data, null, null, null)

        fun success(): CommonResponse<Unit> = CommonResponse(true, null, null, null, null)

        fun <T> fail(
            code: String,
            message: String,
            traceId: String?,
        ): CommonResponse<T> = CommonResponse(false, null, code, message, traceId)
    }
}
