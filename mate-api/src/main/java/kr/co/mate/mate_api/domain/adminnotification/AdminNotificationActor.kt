package kr.co.mate.mate_api.domain.adminnotification

import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/**
 * 인증 경계가 확인한 실제 주체다. 요청 본문에서 이 값을 받지 않는다.
 * @param principal 신뢰한 인증 경계에서 받은 비어 있지 않은 주체 이름
 * @param operatorId 확인된 platform operator의 양수 ID. null이면 운영자 개인의 신원을 확인하지 못했다는 뜻이다.
 * @throws MateException 주체가 공백뿐이거나 운영자 ID가 양수가 아닌 경우
 */
data class AdminNotificationActor(
    val principal: String,
    val operatorId: Long?,
) {
    init {
        if (principal.isBlank() || (operatorId != null && operatorId <= 0)) {
            throw MateException(AdminNotificationErrorCode.INVALID_INPUT)
        }
    }
}
