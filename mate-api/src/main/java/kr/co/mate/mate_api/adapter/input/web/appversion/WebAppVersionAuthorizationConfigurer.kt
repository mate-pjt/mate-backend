package kr.co.mate.mate_api.adapter.input.web.appversion

import kr.co.mate.mate_api.global.security.DomainAuthorizationConfigurer
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer
import org.springframework.stereotype.Component

/** 웹 버전 조회만 로그인 없이 사용할 수 있게 한다. */
@Component
class WebAppVersionAuthorizationConfigurer : DomainAuthorizationConfigurer {
    /** 버전 정보는 공개 값이라 로그인 전 화면도 읽을 수 있게 GET 요청만 허용한다. */
    override fun configureAuthorization(auth: AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry) {
        auth.requestMatchers(HttpMethod.GET, "/api/v1/app-versions/web").permitAll()
    }
}
