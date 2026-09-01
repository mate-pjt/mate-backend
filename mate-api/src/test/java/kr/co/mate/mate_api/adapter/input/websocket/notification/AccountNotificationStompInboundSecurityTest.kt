package kr.co.mate.mate_api.adapter.input.websocket.notification

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.http.HttpHeaders
import org.springframework.messaging.Message
import org.springframework.messaging.simp.stomp.StompCommand
import org.springframework.messaging.simp.stomp.StompHeaderAccessor
import org.springframework.messaging.support.ExecutorSubscribableChannel
import org.springframework.messaging.support.MessageBuilder
import java.security.Principal
import java.util.UUID

class AccountNotificationStompInboundSecurityTest {
    private val channel = ExecutorSubscribableChannel()

    @Test
    fun `valid CONNECT authenticates through the access use case and sets account principal`() {
        var receivedToken: String? = null
        val interceptor =
            AccountNotificationStompInboundInterceptor(
                AccessAuthenticationUseCase { command ->
                    receivedToken = command.accessToken
                    PRINCIPAL
                },
            )

        val connect = frame(StompCommand.CONNECT, authorizationHeaders = listOf("Bearer $ACCESS_TOKEN"))
        val result = interceptor.preSend(connect, channel)

        val accessor = StompHeaderAccessor.wrap(requireNotNull(result))
        assertThat(receivedToken).isEqualTo(ACCESS_TOKEN)
        assertThat(StompHeaderAccessor.wrap(connect).getNativeHeader(HttpHeaders.AUTHORIZATION)).isNull()
        assertThat(accessor.user).isInstanceOf(AccountNotificationStompPrincipal::class.java)
        assertThat(accessor.user?.name).isEqualTo(ACCOUNT_ID.toString())
        assertThat(accessor.user?.name).doesNotContain(ACCESS_TOKEN)
    }

    @Test
    fun `CONNECT updates the original session callback and the stored principal authorizes the next subscription`() {
        val interceptor = interceptor()
        var sessionPrincipal: Principal? = null
        val accessor = StompHeaderAccessor.create(StompCommand.CONNECT)
        accessor.setLeaveMutable(true)
        accessor.addNativeHeader(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
        accessor.setUserChangeCallback { sessionPrincipal = it }
        val connect = MessageBuilder.createMessage(ByteArray(0), accessor.messageHeaders)

        assertThat(interceptor.preSend(connect, channel)).isSameAs(connect)
        assertThat(sessionPrincipal).isInstanceOf(AccountNotificationStompPrincipal::class.java)
        assertThat(sessionPrincipal?.name).isEqualTo(ACCOUNT_ID.toString())

        val subscribe =
            frame(
                StompCommand.SUBSCRIBE,
                destination = AccountNotificationStompInboundInterceptor.SUBSCRIPTION_DESTINATION,
                user = sessionPrincipal,
            )
        assertThat(interceptor.preSend(subscribe, channel)).isSameAs(subscribe)
    }

    @Test
    fun `message without the original STOMP accessor is rejected deterministically`() {
        val message = MessageBuilder.withPayload(ByteArray(0)).build()

        val error = assertThrows<MateException> { interceptor().preSend(message, channel) }

        assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.ACCESS_TOKEN_INVALID)
    }

    @Test
    fun `missing malformed and duplicate CONNECT authorization are rejected before authentication`() {
        var authenticationCalls = 0
        val interceptor =
            AccountNotificationStompInboundInterceptor(
                AccessAuthenticationUseCase {
                    authenticationCalls++
                    PRINCIPAL
                },
            )
        val invalidHeaders =
            listOf(
                emptyList(),
                listOf("Bearer "),
                listOf("Basic credential"),
                listOf("Bearer first,Bearer second"),
                listOf("Bearer first", "Bearer second"),
            )

        invalidHeaders.forEach { headers ->
            val connect = frame(StompCommand.CONNECT, authorizationHeaders = headers)
            val error =
                assertThrows<MateException> {
                    interceptor.preSend(connect, channel)
                }
            assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.ACCESS_TOKEN_INVALID)
            assertThat(StompHeaderAccessor.wrap(connect).getNativeHeader(HttpHeaders.AUTHORIZATION)).isNull()
        }
        assertThat(authenticationCalls).isZero()
    }

    @Test
    fun `authentication use case failure rejects CONNECT with the original security error`() {
        val interceptor =
            AccountNotificationStompInboundInterceptor(
                AccessAuthenticationUseCase { throw MateException(AuthenticationErrorCode.SESSION_INVALID) },
            )

        val connect = frame(StompCommand.CONNECT, authorizationHeaders = listOf("Bearer $ACCESS_TOKEN"))
        val error =
            assertThrows<MateException> {
                interceptor.preSend(connect, channel)
            }

        assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.SESSION_INVALID)
        assertThat(StompHeaderAccessor.wrap(connect).getNativeHeader(HttpHeaders.AUTHORIZATION)).isNull()
    }

    @Test
    fun `lowercase and mixed-case Authorization-like headers are removed before rejection`() {
        var authenticationCalls = 0
        val interceptor =
            AccountNotificationStompInboundInterceptor(
                AccessAuthenticationUseCase {
                    authenticationCalls++
                    PRINCIPAL
                },
            )
        val invalidHeaderSets =
            listOf(
                mapOf(LOWERCASE_AUTHORIZATION to listOf("Bearer $LOWERCASE_TOKEN")),
                mapOf(MIXED_CASE_AUTHORIZATION to listOf("Bearer $MIXED_CASE_TOKEN")),
                mapOf(
                    LOWERCASE_AUTHORIZATION to listOf("Bearer $LOWERCASE_TOKEN"),
                    MIXED_CASE_AUTHORIZATION to listOf("Bearer $MIXED_CASE_TOKEN"),
                ),
            )

        invalidHeaderSets.forEach { nativeHeaders ->
            val connect = frame(StompCommand.CONNECT, nativeHeaders = nativeHeaders)

            val error = assertThrows<MateException> { interceptor.preSend(connect, channel) }

            assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.ACCESS_TOKEN_INVALID)
            assertThat(StompHeaderAccessor.wrap(connect).toNativeHeaderMap().keys)
                .noneMatch { it.equals(HttpHeaders.AUTHORIZATION, ignoreCase = true) }
        }
        assertThat(authenticationCalls).isZero()
    }

    @Test
    fun `authenticated account can subscribe only to the exact notification user queue`() {
        val interceptor = interceptor()
        val allowed =
            frame(
                StompCommand.SUBSCRIBE,
                destination = AccountNotificationStompInboundInterceptor.SUBSCRIPTION_DESTINATION,
                user = STOMP_PRINCIPAL,
            )

        assertThat(interceptor.preSend(allowed, channel)).isSameAs(allowed)

        listOf(
            "/queue/notification-changes",
            "/user/queue/other",
            "/app/notification-changes",
            "/topic/notification-changes",
        ).forEach { destination ->
            val error =
                assertThrows<MateException> {
                    interceptor.preSend(frame(StompCommand.SUBSCRIBE, destination, user = STOMP_PRINCIPAL), channel)
                }
            assertThat(error.errorCode).isEqualTo(GlobalErrorCode.FORBIDDEN)
        }
    }

    @Test
    fun `subscription without authenticated account principal is rejected`() {
        val error =
            assertThrows<MateException> {
                interceptor().preSend(
                    frame(StompCommand.SUBSCRIBE, AccountNotificationStompInboundInterceptor.SUBSCRIPTION_DESTINATION),
                    channel,
                )
            }

        assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.ACCESS_TOKEN_INVALID)
    }

    @Test
    fun `all client SEND frames are rejected even for the allowed queue and authenticated account`() {
        val error =
            assertThrows<MateException> {
                interceptor().preSend(
                    frame(
                        StompCommand.SEND,
                        AccountNotificationStompInboundInterceptor.SUBSCRIPTION_DESTINATION,
                        user = STOMP_PRINCIPAL,
                    ),
                    channel,
                )
            }

        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.FORBIDDEN)
    }

    @Test
    fun `authenticated session can unsubscribe and disconnect without opening destinations`() {
        val interceptor = interceptor()

        listOf(StompCommand.UNSUBSCRIBE, StompCommand.DISCONNECT).forEach { command ->
            val message = frame(command, user = STOMP_PRINCIPAL)
            assertThat(interceptor.preSend(message, channel)).isSameAs(message)
        }
    }

    private fun interceptor() = AccountNotificationStompInboundInterceptor(AccessAuthenticationUseCase { PRINCIPAL })

    private fun frame(
        command: StompCommand,
        destination: String? = null,
        authorizationHeaders: List<String> = emptyList(),
        nativeHeaders: Map<String, List<String>> = emptyMap(),
        user: Principal? = null,
    ): Message<ByteArray> {
        val accessor = StompHeaderAccessor.create(command)
        accessor.setLeaveMutable(true)
        destination?.let(accessor::setDestination)
        authorizationHeaders.forEach { accessor.addNativeHeader(HttpHeaders.AUTHORIZATION, it) }
        nativeHeaders.forEach { (name, values) -> values.forEach { accessor.addNativeHeader(name, it) } }
        accessor.user = user
        return MessageBuilder.createMessage(ByteArray(0), accessor.messageHeaders)
    }

    private companion object {
        const val ACCESS_TOKEN = "header.payload.signature"
        const val LOWERCASE_AUTHORIZATION = "authorization"
        const val MIXED_CASE_AUTHORIZATION = "aUtHoRiZaTiOn"
        const val LOWERCASE_TOKEN = "lowercase.header.payload.signature"
        const val MIXED_CASE_TOKEN = "mixed-case.header.payload.signature"
        const val ACCOUNT_ID = 42L
        val LOGIN_SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000042")
        val PRINCIPAL = AccountPrincipal(ACCOUNT_ID, LOGIN_SESSION_ID)
        val STOMP_PRINCIPAL: Principal = AccountNotificationStompPrincipal(ACCOUNT_ID)
    }
}
