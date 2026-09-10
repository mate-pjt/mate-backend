package kr.co.mate.mate_api.domain.adminnotification

import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/**
 * 전체·회사·개별 중 하나의 대상이다. 실제 활성 자격은 명단 확정 조회가 검사한다.
 * @param type 확정 시 사용할 대상 선택 방식
 * @param companyId 회사 방식에서만 필요한 양수 회사 ID. 다른 방식에서는 null이다.
 * @param accountId 개별 방식에서만 필요한 양수 계정 ID. 다른 방식에서는 null이다.
 * @throws MateException 방식에 맞지 않는 ID 조합이나 양수가 아닌 ID인 경우
 */
data class AdminNotificationTarget(
    val type: AdminNotificationTargetType,
    val companyId: Long? = null,
    val accountId: Long? = null,
) {
    init {
        val valid =
            when (type) {
                AdminNotificationTargetType.ALL_ACTIVE_ACCOUNTS -> companyId == null && accountId == null
                AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS -> companyId != null && companyId > 0 && accountId == null
                AdminNotificationTargetType.ACCOUNT -> accountId != null && accountId > 0 && companyId == null
            }
        if (!valid) throw MateException(AdminNotificationErrorCode.INVALID_INPUT)
    }
}
