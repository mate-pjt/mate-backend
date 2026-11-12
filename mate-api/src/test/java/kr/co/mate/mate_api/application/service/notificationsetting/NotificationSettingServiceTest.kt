package kr.co.mate.mate_api.application.service.notificationsetting

import kr.co.mate.mate_api.application.port.input.notificationsetting.NotificationSetting
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.notificationsetting.NotificationSettingPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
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
        val account = mock(AccountRecord::class.java)
        `when`(account.status).thenReturn(AccountStatus.ACTIVE)
        `when`(accounts.findById(1)).thenReturn(account)
        `when`(accounts.findByIdForUpdate(1)).thenReturn(account)
        val instant = Instant.parse("2026-11-12T00:00:00Z")
        val service = NotificationSettingService(accounts, settings, Clock.fixed(instant, ZoneOffset.UTC))
        assertThat(service.get(1)).isEqualTo(NotificationSetting(true, false))
        assertThat(service.change(1, null, true)).isEqualTo(NotificationSetting(true, true))
        verify(settings).save(1, NotificationSetting(true, true), OffsetDateTime.ofInstant(instant, ZoneOffset.UTC))
    }
}
