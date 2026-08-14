package kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

internal fun <T : Any> requiredAdminFact(
    value: T?,
    message: String,
): T = value ?: adminFactConsistencyError(message)

internal inline fun <reified T : Enum<T>> adminFactEnum(value: String): T =
    enumValues<T>().firstOrNull { it.name == value }
        ?: adminFactConsistencyError("저장된 enum 값을 해석할 수 없습니다. type=${T::class.simpleName}, value=$value")

internal fun adminFactConsistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
