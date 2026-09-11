package kr.co.mate.mate_api.domain.adminnotification

import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/**
 * 불러온 템플릿의 출처다. 직접 작성은 이 객체의 부재로 표현하며 최종 문구의 일치를 요구하지 않는다.
 * @param templateId 불러온 원본 템플릿의 양수 ID
 * @param expectedRevision 불러올 때 확인한 양수 버전. 현재 버전 확인은 새 발송 거래에서 수행한다.
 * @throws MateException ID 또는 버전이 양수가 아닌 경우
 */
data class AdminNotificationTemplateReference(
    val templateId: Long,
    val expectedRevision: Long,
) {
    init {
        if (templateId <= 0 || expectedRevision <= 0) throw MateException(AdminNotificationErrorCode.INVALID_INPUT)
    }
}
