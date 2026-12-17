package kr.co.mate.mate_api.application.service.notificationsetting

import kr.co.mate.mate_api.application.port.input.notificationsetting.NotificationSetting
import kr.co.mate.mate_api.application.port.input.notificationsetting.NotificationSettingUseCase
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.application.port.out.notificationsetting.NotificationSettingPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** 계정 자격을 확인하고 부분 변경을 같은 계정 잠금 안에서 합친다. 야간 수신 동의로 바뀌면 보류 알림을 같은 거래에서 공개한다. */
@Service
@Transactional(readOnly = true)
class NotificationSettingService(
    private val accounts: AccountPort,
    private val settings: NotificationSettingPort,
    private val notifications: AccountNotificationPort,
    private val clock: Clock,
) : NotificationSettingUseCase {
    private val defaultSetting = NotificationSetting(detailAlertsEnabled = true, nightAlertsEnabled = false)

    override fun get(accountId: Long): NotificationSetting {
        requireActive(accounts.findById(accountId))
        return settings.find(accountId) ?: defaultSetting
    }

    @Transactional
    override fun change(
        accountId: Long,
        detail: Boolean?,
        night: Boolean?,
    ): NotificationSetting {
        if (detail == null && night == null) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "변경할 설정이 필요합니다.")
        requireActive(accounts.findByIdForUpdate(accountId))
        val current = settings.find(accountId) ?: defaultSetting
        val detailChanged = detail != null && detail != current.detailAlertsEnabled
        val nightChanged = night != null && night != current.nightAlertsEnabled
        if (!detailChanged && !nightChanged) return current

        val now = clock.instant().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC)
        val updated =
            NotificationSetting(
                detailAlertsEnabled = detail ?: current.detailAlertsEnabled,
                nightAlertsEnabled = night ?: current.nightAlertsEnabled,
                detailAlertsChangedAt = if (detailChanged) now else current.detailAlertsChangedAt,
                nightAlertsChangedAt = if (nightChanged) now else current.nightAlertsChangedAt,
            )
        settings.save(accountId, updated, now)
        // 야간 수신에 새로 동의하면 기다리던 야간 알림을 09:00까지 미루지 않고 지금 보여 준다.
        if (updated.nightAlertsEnabled && !current.nightAlertsEnabled) notifications.releaseHeld(accountId)
        return updated
    }

    /** 존재하지 않거나 비활성인 계정은 설정에 접근할 수 없다. */
    private fun requireActive(account: AccountRecord?) {
        val found = account ?: throw MateException(AccountErrorCode.ACCOUNT_NOT_FOUND)
        if (found.status != AccountStatus.ACTIVE || found.deletedAt != null) throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
    }
}
