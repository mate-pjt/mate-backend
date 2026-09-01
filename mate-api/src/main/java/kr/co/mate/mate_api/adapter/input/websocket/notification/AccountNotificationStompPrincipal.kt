package kr.co.mate.mate_api.adapter.input.websocket.notification

import java.security.Principal

/** 인증된 계정의 여러 WebSocket session을 Spring user destination 하나로 묶는 Principal이다. */
internal class AccountNotificationStompPrincipal(
    private val accountId: Long,
) : Principal {
    /**
     * Spring user destination이 계정별 session을 찾는 안정적인 이름을 반환한다.
     *
     * @return 인증된 양수 account ID의 10진 문자열
     */
    override fun getName(): String = accountId.toString()
}
