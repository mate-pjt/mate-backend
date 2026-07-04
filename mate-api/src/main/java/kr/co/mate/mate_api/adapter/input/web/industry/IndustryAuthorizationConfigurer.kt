package kr.co.mate.mate_api.adapter.input.web.industry

import kr.co.mate.mate_api.global.security.DomainAuthorizationConfigurer
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer
import org.springframework.stereotype.Component

/**
 * 업종 필터 조회 API의 URL 인가 규칙을 등록한다.
 *
 * 사용자 공고 필터 화면에서 업종 옵션을 먼저 확인할 수 있도록 조회 API만 인증 없이 허용한다.
 */
@Component
class IndustryAuthorizationConfigurer : DomainAuthorizationConfigurer {
    override fun configureAuthorization(auth: AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry) {
        auth
            .requestMatchers(HttpMethod.GET, "/api/v1/industries", "/api/v1/industries/categories")
            .permitAll()
    }
}
