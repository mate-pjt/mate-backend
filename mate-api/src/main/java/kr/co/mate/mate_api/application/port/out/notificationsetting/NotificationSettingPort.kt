package kr.co.mate.mate_api.application.port.out.notificationsetting

import kr.co.mate.mate_api.application.port.input.notificationsetting.NotificationSetting
import java.time.OffsetDateTime

/** 인증 계정의 현재 알림 설정 저장 경계다. */
interface NotificationSettingPort {
    /** @param accountId 설정 소유자 ID
     * @return 저장된 선택. null은 아직 설정 행이 없다는 뜻이다.
     */
    fun find(accountId: Long): NotificationSetting?

    /** @param accountId 설정 소유자 ID
     * @param setting 두 항목을 합친 변경 후 선택
     * @param now 변경을 기록할 시각
     */
    fun save(
        accountId: Long,
        setting: NotificationSetting,
        now: OffsetDateTime,
    )
}
