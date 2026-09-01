package kr.co.mate.mate_api.adapter.input.websocket.notification

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.UserBearerTokenExtractor
import org.springframework.http.HttpHeaders
import org.springframework.messaging.Message
import org.springframework.messaging.MessageChannel
import org.springframework.messaging.simp.stomp.StompCommand
import org.springframework.messaging.simp.stomp.StompHeaderAccessor
import org.springframework.messaging.support.ChannelInterceptor
import org.springframework.messaging.support.MessageHeaderAccessor
import org.springframework.stereotype.Component

/** STOMP CONNECT 인증과 계정 알림 구독 allowlist를 client inbound channel에서 집행한다. */
@Component
class AccountNotificationStompInboundInterceptor(
    private val authenticationUseCase: AccessAuthenticationUseCase,
) : ChannelInterceptor {
    /**
     * CONNECT의 단일 Bearer JWT를 기존 WEB 인증 계약으로 확인하고 이후 frame의 command와 destination을 제한한다.
     *
     * @param message client가 보낸 STOMP frame과 native header
     * @param channel WebSocket client inbound message channel
     * @return 인증 Principal이 반영됐거나 허용 여부를 확인한 message
     * @throws MateException 인증이 없거나 잘못됐거나 허용되지 않은 command·destination이면 기존 보안 오류로 거부한다.
     */
    override fun preSend(
        message: Message<*>,
        channel: MessageChannel,
    ): Message<*> {
        val accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor::class.java) ?: invalidToken()
        return when (accessor.command) {
            StompCommand.CONNECT -> authenticate(message, accessor)
            StompCommand.SUBSCRIBE -> authorizeSubscription(message, accessor)
            StompCommand.UNSUBSCRIBE,
            StompCommand.DISCONNECT,
            -> authorizeLifecycle(message, accessor)
            null -> message
            else -> forbidden()
        }
    }

    /** canonical Authorization만 인증에 쓰고 대소문자가 다른 모든 동명 header를 지운 뒤 session Principal을 설정한다. */
    private fun authenticate(
        message: Message<*>,
        accessor: StompHeaderAccessor,
    ): Message<*> {
        val nativeHeaderNames = accessor.toNativeHeaderMap().keys.toList()
        val headers = accessor.getNativeHeader(HttpHeaders.AUTHORIZATION).orEmpty().toList()
        // 인증 성공 여부와 무관하게 이후 framework 예외·진단 경로가 원문 token을 직렬화하지 못하게 한다.
        nativeHeaderNames
            .filter { it.equals(HttpHeaders.AUTHORIZATION, ignoreCase = true) }
            .forEach(accessor::removeNativeHeader)
        val accessToken = UserBearerTokenExtractor.extract(headers) ?: invalidToken()
        val account = authenticationUseCase.authenticate(AccessAuthenticationCommand(accessToken))
        accessor.user = AccountNotificationStompPrincipal(account.accountId)
        return message
    }

    /** 인증된 계정이 자신의 고정 user queue만 구독하게 해 다른 계정·broker destination 접근을 막는다. */
    private fun authorizeSubscription(
        message: Message<*>,
        accessor: StompHeaderAccessor,
    ): Message<*> {
        requireAuthenticated(accessor)
        if (accessor.destination != SUBSCRIPTION_DESTINATION) forbidden()
        return message
    }

    /** 연결된 계정 session의 구독 해제와 종료만 허용하고 message destination은 열지 않는다. */
    private fun authorizeLifecycle(
        message: Message<*>,
        accessor: StompHeaderAccessor,
    ): Message<*> {
        requireAuthenticated(accessor)
        return message
    }

    private fun requireAuthenticated(accessor: StompHeaderAccessor) {
        if (accessor.user !is AccountNotificationStompPrincipal) invalidToken()
    }

    private fun invalidToken(): Nothing = throw MateException(AuthenticationErrorCode.ACCESS_TOKEN_INVALID)

    private fun forbidden(): Nothing = throw MateException(GlobalErrorCode.FORBIDDEN)

    internal companion object {
        const val SUBSCRIPTION_DESTINATION = "/user/queue/notification-changes"
    }
}
