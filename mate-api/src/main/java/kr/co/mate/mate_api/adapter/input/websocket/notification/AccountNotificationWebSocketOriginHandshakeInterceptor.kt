package kr.co.mate.mate_api.adapter.input.websocket.notification

import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.server.ServerHttpRequest
import org.springframework.http.server.ServerHttpResponse
import org.springframework.stereotype.Component
import org.springframework.web.socket.WebSocketHandler
import org.springframework.web.socket.server.HandshakeInterceptor

/** Spring의 same-origin 선허용과 무관하게 설정된 frontend Origin 하나만 handshake 경계에서 허용한다. */
@Component
class AccountNotificationWebSocketOriginHandshakeInterceptor(
    properties: AuthenticationHttpProperties,
) : HandshakeInterceptor {
    private val frontendOrigin = properties.frontendOrigin

    /**
     * Origin header가 정확히 하나이고 설정 문자열과 완전히 같을 때만 WebSocket handshake를 계속한다.
     *
     * Spring 기본 검사는 backend same-origin을 allowed origin보다 먼저 허용하므로 프로젝트의 더 좁은 계약을 여기서 먼저 집행한다.
     * URL과 query는 인증 정보로 읽지 않으며 받은 Origin 값도 로그에 남기지 않는다.
     *
     * @param request handshake HTTP 요청
     * @param response Origin이 거부되면 403 상태를 기록할 handshake HTTP 응답. 허용할 때는 변경하지 않는다.
     * @param wsHandler 연결 뒤 WebSocket frame을 처리할 handler
     * @param attributes 승인된 handshake가 WebSocket session에 넘길 속성
     * @return Origin이 정확히 하나이며 설정값과 완전히 같으면 true, 아니면 false
     */
    override fun beforeHandshake(
        request: ServerHttpRequest,
        response: ServerHttpResponse,
        wsHandler: WebSocketHandler,
        attributes: MutableMap<String, Any>,
    ): Boolean {
        val allowed = request.headers[HttpHeaders.ORIGIN].orEmpty().singleOrNull() == frontendOrigin
        if (!allowed) response.setStatusCode(HttpStatus.FORBIDDEN)
        return allowed
    }

    /**
     * Origin 판정 뒤 별도 상태나 credential을 보존하지 않는다.
     *
     * @param request 완료된 handshake HTTP 요청
     * @param response 완료된 handshake HTTP 응답
     * @param wsHandler WebSocket frame handler
     * @param exception handshake 실패 원인. 성공이면 null이다.
     */
    override fun afterHandshake(
        request: ServerHttpRequest,
        response: ServerHttpResponse,
        wsHandler: WebSocketHandler,
        exception: Exception?,
    ) = Unit
}
