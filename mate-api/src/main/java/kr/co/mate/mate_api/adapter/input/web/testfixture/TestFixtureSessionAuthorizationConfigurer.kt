package kr.co.mate.mate_api.adapter.input.web.testfixture

import kr.co.mate.mate_api.global.config.TestFixtureEnabled
import kr.co.mate.mate_api.global.security.DomainAuthorizationConfigurer
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer
import org.springframework.stereotype.Component

/** 테스트 계정 로그인만 로그인 없이 부를 수 있게 한다. 테스트 서버가 아니면 이 규칙 자체가 없다. */
@Component
@TestFixtureEnabled
class TestFixtureSessionAuthorizationConfigurer : DomainAuthorizationConfigurer {
    override fun configureAuthorization(auth: AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry) {
        auth.requestMatchers(HttpMethod.POST, "/api/v1/test-fixtures/sessions").permitAll()
    }
}
