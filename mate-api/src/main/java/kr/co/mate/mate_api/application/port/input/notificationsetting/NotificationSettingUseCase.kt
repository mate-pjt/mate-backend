package kr.co.mate.mate_api.application.port.input.notificationsetting

/** 인증 계정의 현재 알림 선택을 조회하고 지정한 항목만 변경한다. */
interface NotificationSettingUseCase {
    /**
     * @param accountId 인증된 설정 소유자
     * @return 저장된 선택. 행이 없으면 상세 ON, 야간 OFF
     */
    fun get(accountId: Long): NotificationSetting

    /**
     * @param accountId 인증된 설정 소유자
     * @param detail 상세 알림 선택. null이면 기존 값 유지
     * @param night 야간 선택. null이면 기존 값 유지. 미동의에서 동의로 바꾸면 09:00까지 숨겨 둔 야간 알림이 바로 보인다.
     * @return 변경 후 현재 선택
     */
    fun change(
        accountId: Long,
        detail: Boolean?,
        night: Boolean?,
    ): NotificationSetting
}

/** 상세 알림 수신 선택과 저장된 야간 선택이다. 야간 선택 자체는 전달 시각을 바꾸지 않는다. */
data class NotificationSetting(
    val detailAlertsEnabled: Boolean,
    val nightAlertsEnabled: Boolean,
)
