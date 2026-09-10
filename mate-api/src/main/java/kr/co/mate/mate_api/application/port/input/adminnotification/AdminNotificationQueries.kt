package kr.co.mate.mate_api.application.port.input.adminnotification

import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationContent
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTemplateReference
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 관리자 page의 번호와 크기다. offset은 Long 곱셈으로 계산하며 검색 전용 상한은 검색 입력이 검사한다. */
data class AdminNotificationPageQuery(
    val page: Int = 0,
    val size: Int = 20,
) {
    val offset: Long

    init {
        if (page < 0 || size !in 1..50) {
            throw MateException(AdminNotificationErrorCode.INVALID_INPUT)
        }
        offset = page.toLong() * size
    }
}

/** 검색 원문과 페이지다. 빈 검색으로 개인 정보를 열거하지 않는다. */
class AdminNotificationSearchQuery(
    query: String,
    val pagination: AdminNotificationPageQuery,
) {
    val value: String = query.trim()

    init {
        if (pagination.offset > 100000 ||
            value.codePointCount(0, value.length) !in 2..320 ||
            value.any { it == '\u0000' } ||
            value.codePoints().anyMatch { it in 0xD800..0xDFFF }
        ) {
            throw MateException(AdminNotificationErrorCode.INVALID_INPUT)
        }
    }
}

/** 실제 발송 내용과 출처를 확인할 조회다. 최종 content는 직접 작성과 템플릿 사용 모두 필수다. */
data class PreviewAdminNotificationQuery(
    val target: AdminNotificationTarget,
    val content: AdminNotificationContent,
    val templateReference: AdminNotificationTemplateReference?,
)
