package kr.co.mate.mate_api.application.service.notificationrealtime

import kr.co.mate.mate_api.application.port.input.notificationrealtime.AccountNotificationRealtimeSignalUseCase
import kr.co.mate.mate_api.application.port.out.notificationrealtime.AccountNotificationRealtimeSignal
import kr.co.mate.mate_api.application.port.out.notificationrealtime.AccountNotificationRealtimeSignalPort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** 확정된 알림 변경의 계정 식별자를 검증하고 실시간 재조회 신호로 전달한다. */
@Service
class AccountNotificationRealtimeSignalService(
    private val signalPort: AccountNotificationRealtimeSignalPort,
) : AccountNotificationRealtimeSignalUseCase {
    override fun signalChanged(accountId: Long) {
        if (accountId <= 0L) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        signalPort.publish(AccountNotificationRealtimeSignal(accountId))
    }
}
