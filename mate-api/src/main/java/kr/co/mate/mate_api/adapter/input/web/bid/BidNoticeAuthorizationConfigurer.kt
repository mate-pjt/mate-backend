package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.global.security.DomainAuthorizationConfigurer
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer
import org.springframework.stereotype.Component

/**
 * 공고 조회 API의 URL 인가 규칙을 등록한다.
 *
 * Q1/Q2에서는 공고 목록 조회가 공개 화면이므로 `GET /api/v1/bid-notices`와 하위 조회 경로만 인증 없이 허용한다.
 */
@Component
class BidNoticeAuthorizationConfigurer : DomainAuthorizationConfigurer {
    override fun configureAuthorization(auth: AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry) {
        auth
            .requestMatchers(HttpMethod.GET, "/api/v1/bid-notices", "/api/v1/bid-notices/**")
            .permitAll()
    }
}
