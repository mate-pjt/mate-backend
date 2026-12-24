package kr.co.mate.mate_api.adapter.input.web.auth.agreement

import kr.co.mate.mate_api.global.security.DomainAuthorizationConfigurer
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer
import org.springframework.stereotype.Component

/** 현재 약관 조회만 로그인 없이 사용할 수 있게 한다. */
@Component
class AgreementTermAuthorizationConfigurer : DomainAuthorizationConfigurer {
    /** 약관은 가입하기 전에도 볼 수 있어야 하는 공개 문서라 이 경로의 GET 요청만 허용한다. */
    override fun configureAuthorization(auth: AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry) {
        auth.requestMatchers(HttpMethod.GET, "/api/v1/agreement-terms").permitAll()
    }
}
