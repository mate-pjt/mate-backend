package kr.co.mate.mate_api.application.port.input.notificationrealtime

import kr.co.mate.mate_api.global.exception.MateException

/** DB에 확정된 계정 알림 변경을 전송 기술과 무관한 실시간 재조회 흐름으로 넘기는 입력 경계다. */
interface AccountNotificationRealtimeSignalUseCase {
    /**
     * 알림 저장 transaction이 commit된 계정에 변경 신호를 전달한다.
     *
     * 같은 계정의 신호가 반복되어도 저장 상태를 바꾸거나 중복 제거하지 않고 각각 재조회 힌트로 전달한다.
     *
     * @param accountId 알림이 생성되거나 읽음 상태가 바뀐 계정의 양수 식별자
     * @throws MateException 계정 식별자가 0 이하이면 잘못된 application 입력으로 거부한다.
     */
    fun signalChanged(accountId: Long)
}
