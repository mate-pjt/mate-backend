package kr.co.mate.mate_api.adapter.input.web.notificationemail

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

/** MVC와 Security 어느 쪽에서 종료해도 알림 이메일 응답이 브라우저·중간 캐시에 남지 않게 한다. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class NotificationEmailNoStoreFilter : OncePerRequestFilter() {
    private val paths =
        setOf(
            "/api/v1/me/notification-email-settings",
            "/api/v1/me/notification-email-verifications",
        )

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, NO_STORE)
        filterChain.doFilter(request, response)
    }

    /** MAT-172의 두 공개 경로와 그 하위 endpoint에만 캐시 정책을 적용한다. */
    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.requestURI.removePrefix(request.contextPath)
        return paths.none { path == it || path.startsWith("$it/") }
    }

    private companion object {
        const val NO_STORE = "no-store"
    }
}
