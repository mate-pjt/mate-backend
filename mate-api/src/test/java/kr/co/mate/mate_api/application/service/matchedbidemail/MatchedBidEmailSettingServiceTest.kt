package kr.co.mate.mate_api.application.service.matchedbidemail

import kr.co.mate.mate_api.application.port.input.matchedbidemail.ChangeMatchedBidEmailSettingCommand
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailSettingResult
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailSettingPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailSettingReadModel
import kr.co.mate.mate_api.application.port.out.matchedbidemail.SaveMatchedBidEmailSettingCommand
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset

class MatchedBidEmailSettingServiceTest {
    private val accounts = mock(AccountPort::class.java)
    private val settings = mock(MatchedBidEmailSettingPort::class.java)
    private val now = OffsetDateTime.parse("2026-09-06T08:30:00+09:00")
    private val clock = mock(Clock::class.java)
    private val service = MatchedBidEmailSettingService(accounts, settings, clock)

    @Test
    fun `설정 없는 GET과 OFF PATCH는 기본 false이며 저장과 시각 읽기가 없다`() {
        `when`(accounts.findById(178)).thenReturn(account())
        `when`(accounts.findByIdForUpdate(178)).thenReturn(account())
        val initial = MatchedBidEmailSettingResult(false, null)
        assertThat(service.get(178)).isEqualTo(initial)
        assertThat(service.change(ChangeMatchedBidEmailSettingCommand(178, false))).isEqualTo(initial)
        val order = inOrder(accounts, settings)
        order.verify(accounts).findById(178)
        order.verify(settings).findByAccountId(178)
        order.verify(accounts).findByIdForUpdate(178)
        order.verify(settings).findByAccountId(178)
        verifyNoMoreInteractions(settings)
        verifyNoInteractions(clock)
    }

    @Test
    fun `같은 ON은 no-op이며 실제 OFF 전환은 Account 잠금 이후에만 저장한다`() {
        `when`(accounts.findByIdForUpdate(178)).thenReturn(account())
        `when`(settings.findByAccountId(178)).thenReturn(MatchedBidEmailSettingReadModel(178, true, now.minusDays(1), now.minusDays(1)))
        assertThat(service.change(ChangeMatchedBidEmailSettingCommand(178, true)))
            .isEqualTo(MatchedBidEmailSettingResult(true, now.minusDays(1).withOffsetSameInstant(ZoneOffset.UTC)))
        verifyNoInteractions(clock)
        `when`(clock.instant()).thenReturn(now.toInstant().plusNanos(999))
        val changedAt = OffsetDateTime.parse("2026-09-05T23:30:00Z")
        assertThat(service.change(ChangeMatchedBidEmailSettingCommand(178, false)))
            .isEqualTo(MatchedBidEmailSettingResult(false, changedAt))
        val order = inOrder(accounts, settings)
        order.verify(accounts).findByIdForUpdate(178)
        order.verify(settings).findByAccountId(178)
        order.verify(accounts).findByIdForUpdate(178)
        order.verify(settings).findByAccountId(178)
        order.verify(settings).save(SaveMatchedBidEmailSettingCommand(178, false, changedAt))
        verifyNoMoreInteractions(settings)
    }

    @Test
    fun `없는 비활성 삭제 계정은 설정을 읽기 전에 거부한다`() {
        listOf(
            null to AccountErrorCode.ACCOUNT_NOT_FOUND,
            account().copy(status = AccountStatus.SUSPENDED) to AccountErrorCode.ACCOUNT_NOT_ACTIVE,
            account().copy(deletedAt = now) to AccountErrorCode.ACCOUNT_NOT_ACTIVE,
        ).forEach { (account, expected) ->
            `when`(accounts.findById(178)).thenReturn(account)
            `when`(accounts.findByIdForUpdate(178)).thenReturn(account)
            assertThat(assertThrows<MateException> { service.get(178) }.errorCode).isEqualTo(expected)
            assertThat(
                assertThrows<MateException> { service.change(ChangeMatchedBidEmailSettingCommand(178, true)) }.errorCode,
            ).isEqualTo(expected)
        }
        verifyNoInteractions(settings, clock)
    }

    private fun account() =
        AccountRecord(178, Email.of("owner@example.com"), null, null, null, now, false, AccountStatus.ACTIVE, now, now, null)
}
