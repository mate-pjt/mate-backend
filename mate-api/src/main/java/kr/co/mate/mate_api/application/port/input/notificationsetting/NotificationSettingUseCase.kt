package kr.co.mate.mate_api.application.port.input.notificationsetting

import java.time.OffsetDateTime

/** 인증 계정의 현재 알림 선택을 조회하고 지정한 항목만 변경한다. */
interface NotificationSettingUseCase {
    /**
     * @param accountId 인증된 설정 소유자
     * @return 현재 선택과 항목별 변경 시각. 행이 없으면 상세 ON, 야간 OFF이며 두 시각은 null
     */
    fun get(accountId: Long): NotificationSetting

    /**
     * @param accountId 인증된 설정 소유자
     * @param detail 상세 알림 선택. null이면 기존 값 유지
     * @param night 야간 선택. null이면 기존 값 유지. 미동의에서 동의로 바꾸면 09:00까지 숨겨 둔 야간 알림이 바로 보인다.
     * @return 변경 후 현재 선택과 항목별 변경 시각. 값이 그대로인 항목은 시각도 유지
     */
    fun change(
        accountId: Long,
        detail: Boolean?,
        night: Boolean?,
    ): NotificationSetting
}

/** 상세·야간 알림별 현재 선택과 마지막 변경 시각이다. 변경 이력이 없는 항목의 시각은 null이다. */
data class NotificationSetting(
    val detailAlertsEnabled: Boolean,
    val nightAlertsEnabled: Boolean,
    val detailAlertsChangedAt: OffsetDateTime? = null,
    val nightAlertsChangedAt: OffsetDateTime? = null,
)
