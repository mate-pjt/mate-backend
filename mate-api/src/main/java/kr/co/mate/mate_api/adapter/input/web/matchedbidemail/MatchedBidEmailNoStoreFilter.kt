package kr.co.mate.mate_api.adapter.input.web.matchedbidemail

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

/** 인증·입력 오류로 MVC 이전에 끝난 응답도 수신 설정 캐시에 남지 않도록 한다. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class MatchedBidEmailNoStoreFilter : OncePerRequestFilter() {
    /**
     * 응답이 다른 경계에서 완료되기 전에 캐시 금지 헤더를 설정한다.
     * @param request 수신 설정 경로에 들어온 HTTP 요청
     * @param response 성공·실패 모두 캐시를 금지할 HTTP 응답
     * @param filterChain 인증 및 MVC 처리를 이어갈 필터 흐름
     * @throws jakarta.servlet.ServletException 후속 필터가 요청을 처리할 수 없는 경우
     * @throws java.io.IOException 후속 HTTP 입출력 실패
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
     * 해당 설정 경로와 하위 경로에만 캐시 정책을 적용한다.
     * @param request context path를 포함할 수 있는 요청
     * @return true면 이 기능 밖의 경로여서 건너뛰고, false면 헤더를 설정한다.
     */
    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.requestURI.removePrefix(request.contextPath)
        return path != PATH && !path.startsWith("$PATH/")
    }

    private companion object {
        const val PATH = "/api/v1/me/matched-bid-notice-email-settings"
    }
}
