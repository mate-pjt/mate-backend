package kr.co.mate.mate_api.adapter.input.websocket.notification

import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.server.ServerHttpRequest
import org.springframework.http.server.ServerHttpResponse
import org.springframework.web.socket.WebSocketHandler
import java.net.URI

class AccountNotificationWebSocketOriginHandshakeInterceptorTest {
    private val interceptor =
        AccountNotificationWebSocketOriginHandshakeInterceptor(
            AuthenticationHttpProperties(
                frontendOrigin = FRONTEND_ORIGIN,
                refreshCookieSecure = false,
                refreshOriginRequired = false,
                allowedFrontendOrigins = listOf(FRONTEND_ORIGIN),
            ),
        )
    private val handler = mock(WebSocketHandler::class.java)

    @Test
    fun `exactly one configured frontend Origin allows handshake`() {
        val response = mock(ServerHttpResponse::class.java)

        assertThat(beforeHandshake(request(listOf(FRONTEND_ORIGIN)), response)).isTrue()
        verifyNoInteractions(response)
    }

    @Test
    fun `missing foreign backend same-origin multiple combined wildcard and normalized variants are rejected`() {
        listOf(
            emptyList(),
            listOf("https://foreign.mate.example"),
            listOf(BACKEND_ORIGIN),
            listOf(FRONTEND_ORIGIN, FRONTEND_ORIGIN),
            listOf("$FRONTEND_ORIGIN,https://foreign.mate.example"),
            listOf("*"),
            listOf("HTTPS://app.mate.example"),
            listOf("$FRONTEND_ORIGIN/"),
            listOf("$FRONTEND_ORIGIN:443"),
            listOf(" $FRONTEND_ORIGIN"),
            listOf("$FRONTEND_ORIGIN "),
        ).forEach { origins ->
            val response = mock(ServerHttpResponse::class.java)
            assertThat(beforeHandshake(request(origins), response)).describedAs("origins=%s", origins).isFalse()
            verify(response).setStatusCode(HttpStatus.FORBIDDEN)
        }
    }

    @Test
    fun `query token cannot compensate for a rejected Origin and is not inspected`() {
        val request =
            request(
                listOf("https://foreign.mate.example"),
                URI("https://backend.mate.example/ws/v1/notifications?access_token=must-not-be-read"),
            )

        val response = mock(ServerHttpResponse::class.java)

        assertThat(beforeHandshake(request, response)).isFalse()
        verify(response).setStatusCode(HttpStatus.FORBIDDEN)
        verify(request, never()).uri
    }

    private fun beforeHandshake(
        request: ServerHttpRequest,
        response: ServerHttpResponse,
    ): Boolean = interceptor.beforeHandshake(request, response, handler, mutableMapOf())

    private fun request(
        origins: List<String>,
        uri: URI = URI("https://backend.mate.example/ws/v1/notifications"),
    ): ServerHttpRequest {
        val request = mock(ServerHttpRequest::class.java)
        val headers = HttpHeaders()
        origins.forEach { headers.add(HttpHeaders.ORIGIN, it) }
        `when`(request.headers).thenReturn(headers)
        `when`(request.uri).thenReturn(uri)
        clearInvocations(request)
        return request
    }

    private companion object {
        const val FRONTEND_ORIGIN = "https://app.mate.example"
        const val BACKEND_ORIGIN = "https://backend.mate.example"
    }
}
