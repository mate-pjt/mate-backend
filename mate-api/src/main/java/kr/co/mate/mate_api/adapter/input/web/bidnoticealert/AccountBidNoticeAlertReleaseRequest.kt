package kr.co.mate.mate_api.adapter.input.web.bidnoticealert

import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertReleaseScope
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import tools.jackson.databind.JsonNode

/**
 * 공고 알림 일괄 해제 HTTP 입력. SELECTED의 공고 ID는 JSON 정수로만 받아 중복을 한 번으로 줄이고, ALL은 ID 필드를 받지 않는다.
 *
 * @property bidNoticeIds 요청 순서를 유지한 채 중복을 없앤 공고 ID. ALL이면 빈 목록이다.
 */
data class AccountBidNoticeAlertReleaseRequest(
    val scope: AccountBidNoticeAlertReleaseScope,
    val bidNoticeIds: List<Long>,
) {
    companion object {
        /**
         * JSON 타입·허용 키를 검증해 다른 계정 지정, 문자열·실수 숫자의 암묵 변환, 범위 밖 ID를 막는다.
         * 개수 상한 1,000개는 중복을 없애기 전 원래 배열에 적용한다.
         *
         * @param body 해제 요청 JSON 객체
         * @return 타입 변환으로 값을 바꾸지 않고 중복만 없앤 해제 요청
         * @throws MateException scope·ID 타입·키·개수·범위가 잘못됐으면 INVALID_INPUT_VALUE
         */
        fun fromJson(body: JsonNode): AccountBidNoticeAlertReleaseRequest {
            if (!body.isObject || !body.path("scope").isString) invalid()
            val scope = AccountBidNoticeAlertReleaseScope.entries.firstOrNull { it.name == body.path("scope").stringValue() } ?: invalid()
            val keys = body.properties().map { it.key }.toSet()
            if (scope == AccountBidNoticeAlertReleaseScope.ALL) {
                if (keys != setOf("scope")) invalid()
                return AccountBidNoticeAlertReleaseRequest(scope, emptyList())
            }
            val ids = body.path("bidNoticeIds")
            if (keys != setOf("scope", "bidNoticeIds") || !ids.isArray || ids.size() !in 1..MAX_IDS) invalid()
            return AccountBidNoticeAlertReleaseRequest(
                scope,
                (0 until ids.size())
                    .map { index ->
                        val it = ids[index]
                        if (!it.isIntegralNumber || !it.canConvertToLong() || it.longValue() <= 0L) invalid()
                        it.longValue()
                    }.distinct(),
            )
        }

        private const val MAX_IDS = 1000

        private fun invalid(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
    }
}

/**
 * 공고 알림 일괄 해제 HTTP 결과.
 *
 * @property releasedCount 이번 요청으로 켜진 상태에서 꺼진 알림 수. 이미 꺼졌거나 등록하지 않은 공고는 세지 않는다.
 * @property counts 해제 직후 알림 설정 공고 목록의 분류별 공고 수. 목록 조회 응답의 counts와 같은 규칙이다.
 */
data class AccountBidNoticeAlertReleaseResponse(
    val releasedCount: Long,
    val counts: AccountBidNoticeAlertCategoryCountsResponse,
)
