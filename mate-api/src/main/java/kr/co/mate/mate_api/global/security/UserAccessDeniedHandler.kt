package kr.co.mate.mate_api.global.security

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.access.AccessDeniedHandler

/** Spring Security가 anonymous 요청을 access denied로 분류해도 사용자 API의 인증 누락은 401로 유지한다. */
class UserAccessDeniedHandler(
    private val responseWriter: SecurityErrorResponseWriter,
) : AccessDeniedHandler {
    /** anonymous는 access token 오류로, 인증된 principal의 권한 부족은 기존 공통 403으로 응답한다. */
    override fun handle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        accessDeniedException: AccessDeniedException,
    ) {
        val authentication = SecurityContextHolder.getContext().authentication
        val errorCode =
            if (authentication == null || authentication is AnonymousAuthenticationToken) {
                AuthenticationErrorCode.ACCESS_TOKEN_INVALID
            } else {
                GlobalErrorCode.FORBIDDEN
            }
        responseWriter.write(response, errorCode)
    }
}
