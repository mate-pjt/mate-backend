package kr.co.mate.mate_api.global.security

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import kr.co.mate.mate_api.application.port.input.adminauth.AdminSessionUseCase
import kr.co.mate.mate_api.global.config.properties.AdminAuthProperties
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import org.springframework.http.HttpHeaders
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.filter.OncePerRequestFilter

/**
 * 관리자 API 요청을 관리자 세션 쿠키로 인증한다.
 *
 * Authorization 헤더가 없고 세션 쿠키가 있는 관리자 API 요청만 맡는다. Authorization 헤더가 있는 요청은
 * 지금처럼 내부 토큰 filter가 검사하므로, 사용자 access JWT는 관리자 API에서 받아들여지지 않는다.
 * 인증하면 ROLE_ADMIN과 역할별 ROLE_SUPER_ADMIN 또는 ROLE_OPERATOR를 부여한다.
 */
class AdminSessionFilter(
    private val useCase: AdminSessionUseCase,
    private val adminProperties: AdminAuthProperties,
    private val httpProperties: AuthenticationHttpProperties,
    private val responseWriter: SecurityErrorResponseWriter,
) : OncePerRequestFilter() {
    /** 이 filter가 맡지 않는 요청은 건드리지 않는다. */
    public override fun shouldNotFilter(request: HttpServletRequest): Boolean = !handles(request)

    /**
     * 변경 요청은 관리자 화면 Origin을 먼저 확인하고(아니면 403), 세션이 쓸 수 없으면 쿠키를 지우며 401로 끝낸다.
     * 세션이 유효하면 이번 요청에서 읽은 역할로 인증 정보를 채운다.
     */
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        if (request.method !in SAFE_METHODS && !AdminSessionCookie.hasAdminOrigin(request, adminProperties.adminOrigin)) {
            responseWriter.write(response, AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
            return
        }
        val account = AdminSessionCookie.read(request)?.let(useCase::authenticate)
        if (account == null) {
            response.addHeader(HttpHeaders.SET_COOKIE, AdminSessionCookie.clear(httpProperties.refreshCookieSecure).toString())
            responseWriter.write(response, GlobalErrorCode.UNAUTHORIZED)
            return
        }
        val context = SecurityContextHolder.createEmptyContext()
        context.authentication =
            UsernamePasswordAuthenticationToken(
                AdminPrincipal(account.id, account.email, account.role),
                null,
                listOf(SimpleGrantedAuthority(ADMIN_AUTHORITY), SimpleGrantedAuthority("ROLE_${account.role.name}")),
            )
        SecurityContextHolder.setContext(context)
        filterChain.doFilter(request, response)
    }

    companion object {
        const val ADMIN_AUTHORITY = "ROLE_ADMIN"
        private const val ADMIN_API_PREFIX = "/api/v1/admin/"
        private const val ADMIN_AUTH_PREFIX = "/api/v1/admin/auth/"
        private val SAFE_METHODS = setOf("GET", "HEAD", "OPTIONS")

        /**
         * 관리자 세션으로 인증할 요청인지 판단한다. 내부 토큰 filter도 같은 기준으로 이 요청을 건너뛴다.
         * @param request 들어온 요청
         * @return 로그인·로그아웃 경로가 아닌 관리자 API이고, Authorization 헤더가 없고, 세션 쿠키가 있으면 true
         */
        fun handles(request: HttpServletRequest): Boolean {
            val path = request.requestURI
            return path.startsWith(ADMIN_API_PREFIX) &&
                !path.startsWith(ADMIN_AUTH_PREFIX) &&
                request.getHeader(HttpHeaders.AUTHORIZATION) == null &&
                request.cookies.orEmpty().any { it.name == AdminSessionCookie.NAME }
        }
    }
}
