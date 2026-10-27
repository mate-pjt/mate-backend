package kr.co.mate.mate_api.adapter.input.web.notification

import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationDeletionScope
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import tools.jackson.databind.JsonNode

/** 삭제 HTTP 입력. SELECTED의 ID는 JSON 정수로만 받으며 ALL은 ID 필드를 받지 않는다. */
data class AccountNotificationDeletionRequest(
    val scope: AccountNotificationDeletionScope,
    val notificationIds: List<Long>,
) {
    companion object {
        /**
         * JSON 타입·허용 키를 검증하여 다른 계정 지정이나 숫자 절삭을 차단한다.
         * @param body 삭제 요청 JSON 객체
         * @return 타입 변환으로 값을 바꾸지 않은 삭제 요청
         * @throws MateException scope·ID 타입·키·범위가 잘못됐으면 INVALID_INPUT_VALUE
         */
        fun fromJson(body: JsonNode): AccountNotificationDeletionRequest {
            if (!body.isObject || !body.path("scope").isString) invalid()
            val scope = AccountNotificationDeletionScope.entries.firstOrNull { it.name == body.path("scope").stringValue() } ?: invalid()
            val keys = body.properties().map { it.key }.toSet()
            if (scope == AccountNotificationDeletionScope.ALL) {
                if (keys != setOf("scope")) invalid()
                return AccountNotificationDeletionRequest(scope, emptyList())
            }
            val ids = body.path("notificationIds")
            if (keys != setOf("scope", "notificationIds") || !ids.isArray || ids.size() !in 1..1000) invalid()
            return AccountNotificationDeletionRequest(
                scope,
                (0 until ids.size()).map { index ->
                    val it = ids[index]
                    if (!it.isIntegralNumber || !it.canConvertToLong() || it.longValue() <= 0L) invalid()
                    it.longValue()
                },
            )
        }

        private fun invalid(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
    }
}

/** 삭제 HTTP 결과. deletedCount는 이번 요청의 변경 수, unreadCount는 이후 조회한 미확인 수다. */
data class AccountNotificationDeletionResponse(
    val deletedCount: Long,
    val unreadCount: Long,
)
