package kr.co.mate.mate_api.application.service.notificationsetting

import kr.co.mate.mate_api.application.port.input.notificationsetting.NotificationSetting
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.application.port.out.notificationsetting.NotificationSettingPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class NotificationSettingServiceTest {
    @Test
    fun `설정이 없으면 상세 ON 야간 OFF이고 부분 변경은 나머지를 보존한다`() {
        val accounts = mock(AccountPort::class.java)
        val settings = mock(NotificationSettingPort::class.java)
        val notifications = mock(AccountNotificationPort::class.java)
        val account = mock(AccountRecord::class.java)
        `when`(account.status).thenReturn(AccountStatus.ACTIVE)
        `when`(accounts.findById(1)).thenReturn(account)
        `when`(accounts.findByIdForUpdate(1)).thenReturn(account)
        val instant = Instant.parse("2026-11-12T00:00:00Z")
        val service = NotificationSettingService(accounts, settings, notifications, Clock.fixed(instant, ZoneOffset.UTC))
        assertThat(service.get(1)).isEqualTo(NotificationSetting(true, false))
        val now = OffsetDateTime.ofInstant(instant, ZoneOffset.UTC)
        val expected = NotificationSetting(true, true, nightAlertsChangedAt = now)
        assertThat(service.change(1, null, true)).isEqualTo(expected)
        verify(settings).save(1, expected, now)
        verify(notifications).releaseHeld(1)
    }

    @Test
    fun `같은 값은 두 시각을 유지하고 동시에 바뀐 두 항목은 같은 시각을 기록한다`() {
        val accounts = mock(AccountPort::class.java)
        val settings = mock(NotificationSettingPort::class.java)
        val notifications = mock(AccountNotificationPort::class.java)
        val account = mock(AccountRecord::class.java)
        `when`(account.status).thenReturn(AccountStatus.ACTIVE)
        `when`(accounts.findByIdForUpdate(1)).thenReturn(account)
        val now = OffsetDateTime.parse("2026-11-12T00:00:00.123456Z")
        val current = NotificationSetting(false, true, now.minusDays(2), now.minusDays(1))
        `when`(settings.find(1)).thenReturn(current)
        val clock = Clock.fixed(now.toInstant().plusNanos(999), ZoneOffset.UTC)
        val service = NotificationSettingService(accounts, settings, notifications, clock)

        assertThat(service.change(1, false, true)).isEqualTo(current)
        val updated = NotificationSetting(true, false, now, now)
        assertThat(service.change(1, true, false)).isEqualTo(updated)
        verify(settings).save(1, updated, now)
        verify(notifications, never()).releaseHeld(1)
    }

    @Test
    fun `야간 수신을 끄거나 상세 알림만 바꾸면 보류 알림을 공개하지 않는다`() {
        val accounts = mock(AccountPort::class.java)
        val settings = mock(NotificationSettingPort::class.java)
        val notifications = mock(AccountNotificationPort::class.java)
        val account = mock(AccountRecord::class.java)
        `when`(account.status).thenReturn(AccountStatus.ACTIVE)
        `when`(accounts.findByIdForUpdate(1)).thenReturn(account)
        `when`(settings.find(1)).thenReturn(NotificationSetting(true, true), NotificationSetting(true, false))
        val service = NotificationSettingService(accounts, settings, notifications, Clock.systemUTC())

        service.change(1, null, false)
        service.change(1, false, null)

        verify(notifications, never()).releaseHeld(1)
    }
}
