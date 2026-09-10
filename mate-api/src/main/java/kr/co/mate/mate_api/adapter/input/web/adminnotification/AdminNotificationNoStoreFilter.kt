package kr.co.mate.mate_api.adapter.input.web.adminnotification

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

/** 인증 실패와 MVC binding 오류보다 먼저 이 기능 응답의 저장을 금지한다. 공통 Security 설정은 바꾸지 않는다. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class AdminNotificationNoStoreFilter : OncePerRequestFilter() {
    private val paths =
        setOf(
            "/api/v1/admin/notification-templates",
            "/api/v1/admin/notification-targets",
            "/api/v1/admin/notification-previews",
            "/api/v1/admin/notification-dispatches",
        )

    /**
     * 기능 경로의 캐시 저장을 막은 뒤 기존 요청 처리를 계속한다.
     * @param request 현재 HTTP 요청
     * @param response 인증/JSON 오류에도 유지할 응답
     * @param filterChain 기존 보안·MVC 처리
     */
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
        filterChain.doFilter(request, response)
    }

    /**
     * 기능 경로와 정확한 하위 경로만 선택한다.
     * @param request contextPath를 제외해 비교할 HTTP 요청
     * @return true이면 기능 외 경로이므로 이 filter를 건너뛴다.
     */
    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.requestURI.removePrefix(request.contextPath)
        return paths.none { path == it || path.startsWith("$it/") }
    }
}
