package kr.co.mate.mate_api.application.service.notificationrealtime

import kr.co.mate.mate_api.application.port.out.notificationrealtime.AccountNotificationRealtimeSignal
import kr.co.mate.mate_api.application.port.out.notificationrealtime.AccountNotificationRealtimeSignalPort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class AccountNotificationRealtimeSignalServiceTest {
    private val signalPort = RecordingSignalPort()
    private val service = AccountNotificationRealtimeSignalService(signalPort)

    @Test
    fun `positive account identifier delegates one minimal refresh signal`() {
        service.signalChanged(ACCOUNT_ID)

        assertThat(signalPort.signals).containsExactly(AccountNotificationRealtimeSignal(ACCOUNT_ID))
    }

    @Test
    fun `delegation preserves the exact account identifier`() {
        val accountId = Long.MAX_VALUE

        service.signalChanged(accountId)

        assertThat(signalPort.signals.single().accountId).isEqualTo(accountId)
    }

    @ParameterizedTest
    @ValueSource(longs = [0, -1, Long.MIN_VALUE])
    fun `non-positive account identifier is rejected without delegation`(accountId: Long) {
        val error = assertThrows<MateException> { service.signalChanged(accountId) }

        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(signalPort.signals).isEmpty()
    }

    @Test
    fun `duplicate calls remain harmless refresh hints without service state`() {
        service.signalChanged(ACCOUNT_ID)
        service.signalChanged(ACCOUNT_ID)

        assertThat(signalPort.signals).containsExactly(
            AccountNotificationRealtimeSignal(ACCOUNT_ID),
            AccountNotificationRealtimeSignal(ACCOUNT_ID),
        )
    }

    private class RecordingSignalPort : AccountNotificationRealtimeSignalPort {
        val signals = mutableListOf<AccountNotificationRealtimeSignal>()

        override fun publish(signal: AccountNotificationRealtimeSignal) {
            signals += signal
        }
    }

    private companion object {
        const val ACCOUNT_ID = 42L
    }
}
