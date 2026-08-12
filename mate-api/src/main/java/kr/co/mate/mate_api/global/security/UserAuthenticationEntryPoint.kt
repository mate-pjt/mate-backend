package kr.co.mate.mate_api.global.security

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint

/** 인증이 필요한 API에 access token이 없을 때 공통 ACCESS_TOKEN_INVALID 응답을 반환한다. */
class UserAuthenticationEntryPoint(
    private val responseWriter: SecurityErrorResponseWriter,
) : AuthenticationEntryPoint {
    /** Spring Security의 미인증 요청을 사용자 access token 오류 계약으로 변환한다. */
    override fun commence(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authException: AuthenticationException,
    ) {
        responseWriter.write(response, AuthenticationErrorCode.ACCESS_TOKEN_INVALID)
    }
}
