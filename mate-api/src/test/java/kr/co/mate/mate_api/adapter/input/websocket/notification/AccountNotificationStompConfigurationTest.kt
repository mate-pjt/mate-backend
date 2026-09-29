package kr.co.mate.mate_api.adapter.input.websocket.notification

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler
import org.springframework.messaging.simp.config.ChannelRegistration
import org.springframework.messaging.simp.config.MessageBrokerRegistry
import org.springframework.messaging.support.ExecutorSubscribableChannel
import org.springframework.web.socket.config.annotation.StompEndpointRegistry
import org.springframework.web.socket.config.annotation.StompWebSocketEndpointRegistration
import java.util.UUID

class AccountNotificationStompConfigurationTest {
    private val httpProperties =
        AuthenticationHttpProperties(
            frontendOrigin = FRONTEND_ORIGIN,
            refreshCookieSecure = false,
            refreshOriginRequired = false,
            allowedFrontendOrigins = listOf(FRONTEND_ORIGIN),
        )
    private val interceptor =
        AccountNotificationStompInboundInterceptor(
            AccessAuthenticationUseCase { AccountPrincipal(42L, UUID.randomUUID()) },
        )
    private val originHandshakeInterceptor = AccountNotificationWebSocketOriginHandshakeInterceptor(httpProperties)
    private val configuration =
        AccountNotificationWebSocketConfiguration(
            httpProperties,
            interceptor,
            originHandshakeInterceptor,
        )

    @Test
    fun `native endpoint uses the exact configured frontend origin without wildcard patterns`() {
        val registry = mock(StompEndpointRegistry::class.java)
        val endpoint = mock(StompWebSocketEndpointRegistration::class.java)
        `when`(registry.addEndpoint(AccountNotificationWebSocketConfiguration.ENDPOINT)).thenReturn(endpoint)

        configuration.registerStompEndpoints(registry)

        val order = inOrder(endpoint)
        order.verify(endpoint).addInterceptors(originHandshakeInterceptor)
        order.verify(endpoint).setAllowedOrigins(FRONTEND_ORIGIN)
        assertThat(mockingDetails(endpoint).invocations.map { it.method.name })
            .doesNotContain("setAllowedOriginPatterns", "withSockJS")
    }

    @Test
    fun `simple broker owns queue destinations and user delivery uses the user prefix`() {
        val registry = InspectableMessageBrokerRegistry()

        configuration.configureMessageBroker(registry)

        assertThat(registry.applicationPrefixes()).containsExactly(AccountNotificationWebSocketConfiguration.APPLICATION_PREFIX)
        assertThat(registry.userPrefix()).isEqualTo(AccountNotificationWebSocketConfiguration.USER_PREFIX)
        assertThat(registry.simpleBroker().destinationPrefixes)
            .containsExactly(AccountNotificationWebSocketConfiguration.QUEUE_PREFIX)
    }

    @Test
    fun `client inbound channel installs the STOMP security interceptor`() {
        val registration = InspectableChannelRegistration()

        configuration.configureClientInboundChannel(registration)

        assertThat(registration.registeredInterceptors()).containsExactly(interceptor)
    }

    private class InspectableMessageBrokerRegistry : MessageBrokerRegistry(CHANNEL, CHANNEL) {
        fun applicationPrefixes(): Collection<String> = requireNotNull(super.getApplicationDestinationPrefixes())

        fun userPrefix(): String = requireNotNull(super.getUserDestinationPrefix())

        fun simpleBroker(): SimpleBrokerMessageHandler = requireNotNull(super.getSimpleBroker(CHANNEL))

        private companion object {
            val CHANNEL = ExecutorSubscribableChannel()
        }
    }

    private class InspectableChannelRegistration : ChannelRegistration() {
        fun registeredInterceptors() = super.getInterceptors()
    }

    private companion object {
        const val FRONTEND_ORIGIN = "https://app.mate.example"
    }
}
