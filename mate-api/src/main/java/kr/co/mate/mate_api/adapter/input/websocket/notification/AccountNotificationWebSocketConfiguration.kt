package kr.co.mate.mate_api.adapter.input.websocket.notification

import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.springframework.context.annotation.Configuration
import org.springframework.messaging.simp.config.ChannelRegistration
import org.springframework.messaging.simp.config.MessageBrokerRegistry
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker
import org.springframework.web.socket.config.annotation.StompEndpointRegistry
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer

/** native WebSocket/STOMP endpoint와 local Simple Broker의 계정별 user queue를 구성한다. */
@Configuration(proxyBeanMethods = false)
@EnableWebSocketMessageBroker
class AccountNotificationWebSocketConfiguration(
    private val httpProperties: AuthenticationHttpProperties,
    private val inboundInterceptor: AccountNotificationStompInboundInterceptor,
    private val originHandshakeInterceptor: AccountNotificationWebSocketOriginHandshakeInterceptor,
) : WebSocketMessageBrokerConfigurer {
    /**
     * 프로젝트 exact-origin interceptor를 Spring 기본 origin 방어보다 먼저 두고 native WebSocket endpoint를 연다.
     *
     * @param registry STOMP handshake endpoint 등록 경계
     */
    override fun registerStompEndpoints(registry: StompEndpointRegistry) {
        val endpoint = registry.addEndpoint(ENDPOINT)
        endpoint.addInterceptors(originHandshakeInterceptor)
        endpoint.setAllowedOrigins(httpProperties.frontendOrigin)
    }

    /**
     * 현재 인스턴스 session에만 전달하는 Simple Broker와 user destination prefix를 설정한다.
     *
     * @param registry application destination과 local broker destination 등록 경계
     */
    override fun configureMessageBroker(registry: MessageBrokerRegistry) {
        registry.setApplicationDestinationPrefixes(APPLICATION_PREFIX)
        registry.setUserDestinationPrefix(USER_PREFIX)
        registry.enableSimpleBroker(QUEUE_PREFIX)
    }

    /**
     * 모든 client STOMP frame이 인증·destination allowlist를 거치도록 inbound interceptor를 등록한다.
     *
     * @param registration client inbound channel 설정 경계
     */
    override fun configureClientInboundChannel(registration: ChannelRegistration) {
        registration.interceptors(inboundInterceptor)
    }

    internal companion object {
        const val ENDPOINT = "/ws/v1/notifications"
        const val APPLICATION_PREFIX = "/app"
        const val USER_PREFIX = "/user"
        const val QUEUE_PREFIX = "/queue"
    }
}
