package kr.co.mate.mate_api.global.security

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.http.HttpHeaders
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.filter.OncePerRequestFilter
import java.util.Collections

/** 일반 사용자 API의 단일 Bearer JWT를 검증하되 internal·admin·auth 인증 체계에는 관여하지 않는다. */
class UserAccessTokenFilter(
    private val useCase: AccessAuthenticationUseCase,
    private val responseWriter: SecurityErrorResponseWriter,
) : OncePerRequestFilter() {
    /** 사용자 API가 아니거나 별도 인증 계약을 가진 경로는 이 filter에서 완전히 제외한다. */
    public override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.requestURI
        return !path.startsWith(USER_API_PREFIX) || EXCLUDED_PREFIXES.any { path == it || path.startsWith("$it/") }
    }

    /** 헤더가 없으면 통과시키고, 헤더가 있으면 단일 Bearer JWT만 인증한다. */
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val authorizationHeaders = Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION))
        if (authorizationHeaders.isEmpty()) {
            filterChain.doFilter(request, response)
            return
        }
        val accessToken = UserBearerTokenExtractor.extract(authorizationHeaders)
        if (accessToken == null) {
            responseWriter.write(response, AuthenticationErrorCode.ACCESS_TOKEN_INVALID)
            return
        }

        try {
            val principal = useCase.authenticate(AccessAuthenticationCommand(accessToken))
            val context = SecurityContextHolder.createEmptyContext()
            context.authentication = UsernamePasswordAuthenticationToken(principal, null, emptyList())
            SecurityContextHolder.setContext(context)
            filterChain.doFilter(request, response)
        } catch (exception: MateException) {
            if (exception.errorCode !in EXPECTED_AUTHENTICATION_ERRORS) {
                throw exception
            }
            responseWriter.write(response, exception.errorCode)
        }
    }

    private companion object {
        const val USER_API_PREFIX = "/api/v1/"
        val EXCLUDED_PREFIXES = listOf("/internal", "/api/v1/admin", "/api/v1/auth")
        val EXPECTED_AUTHENTICATION_ERRORS =
            setOf(
                AuthenticationErrorCode.ACCESS_TOKEN_INVALID,
                AuthenticationErrorCode.SESSION_REPLACED,
                AuthenticationErrorCode.SESSION_INVALID,
                AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE,
            )
    }
}
