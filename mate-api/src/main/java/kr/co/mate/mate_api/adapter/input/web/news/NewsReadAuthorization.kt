package kr.co.mate.mate_api.adapter.input.web.news

import kr.co.mate.mate_api.global.security.DomainAuthorizationConfigurer
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer
import org.springframework.stereotype.Component

/** POL-27의 공개 목록과 상세 GET만 익명 조회를 허용한다. 관리자 작성 경로는 기존 내부 인증을 유지한다. */
@Component
class NewsReadAuthorization : DomainAuthorizationConfigurer {
    /** 뉴스 공개 조회가 공통 사용자 인증 규칙에 우선하도록 두 읽기 경로만 등록한다. */
    override fun configureAuthorization(auth: AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry) {
        auth.requestMatchers(HttpMethod.GET, "/api/v1/news", "/api/v1/news/{id}").permitAll()
    }
}
