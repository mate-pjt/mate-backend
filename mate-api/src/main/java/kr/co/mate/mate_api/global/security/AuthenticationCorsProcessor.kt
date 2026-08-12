package kr.co.mate.mate_api.global.security

import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import org.springframework.http.server.ServerHttpResponse
import org.springframework.http.server.ServletServerHttpResponse
import org.springframework.web.cors.DefaultCorsProcessor
import java.io.IOException

/** 인증 API CORS 거부를 일반 문자열 대신 공통 INVALID_REQUEST_ORIGIN JSON으로 응답한다. */
class AuthenticationCorsProcessor(
    private val responseWriter: SecurityErrorResponseWriter,
) : DefaultCorsProcessor() {
    /** CORS 검증 실패 시 cookie를 건드리지 않고 공통 403 응답만 작성한다. */
    @Throws(IOException::class)
    override fun rejectRequest(response: ServerHttpResponse) {
        val servletResponse = (response as ServletServerHttpResponse).servletResponse
        responseWriter.write(servletResponse, AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
    }
}
