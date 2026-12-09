package kr.co.mate.mate_api.adapter.input.web.bidnoticealert

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

/** MVC와 Security 어느 쪽에서 종료해도 개인 공고 알림 응답이 브라우저·중간 캐시에 남지 않게 한다. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class AccountBidNoticeAlertNoStoreFilter : OncePerRequestFilter() {
    /**
     * 인증·검증 단계에서 요청이 끝나더라도 개인 알림 정보가 캐시되지 않도록 다음 필터보다 먼저 no-store를 설정한다.
     *
     * @param request 현재 HTTP 요청
     * @param response no-store 정책을 기록할 HTTP 응답
     * @param filterChain no-store 설정 후 계속 실행할 필터 체인
     */
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, NO_STORE)
        filterChain.doFilter(request, response)
    }

    /**
     * 공고 알림 관리 endpoint에 이 필터를 적용할지 판단한다.
     *
     * @param request context path를 제외한 요청 경로를 판정할 HTTP 요청
     * @return 공고 알림 관리 기본 경로나 하위 경로, 알림 일괄 해제 경로이면 false, 그 밖의 경로이면 true
     */
    public override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.requestURI.removePrefix(request.contextPath)
        return path != BASE_PATH && !path.startsWith("$BASE_PATH/") && path != RELEASE_PATH
    }

    private companion object {
        const val BASE_PATH = "/api/v1/me/bid-notice-alerts"
        const val RELEASE_PATH = "/api/v1/me/bid-notice-alert-releases"
        const val NO_STORE = "no-store"
    }
}
