package kr.co.mate.mate_api.global.security

import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer
import org.springframework.security.web.access.intercept.AuthorizationFilter

/** 사용자 JWT filter와 인증 누락 entry point를 Spring Security chain에 연결한다. */
class UserApiSecurityConfigurer(
    private val userAccessTokenFilter: UserAccessTokenFilter,
    private val authenticationEntryPoint: UserAuthenticationEntryPoint,
    private val accessDeniedHandler: UserAccessDeniedHandler,
) : AbstractHttpConfigurer<UserApiSecurityConfigurer, HttpSecurity>() {
    /** 기본 configurer들이 조립되기 전에 사용자 인증 실패 handler를 등록한다. */
    override fun init(http: HttpSecurity) {
        http.exceptionHandling {
            it
                .authenticationEntryPoint(authenticationEntryPoint)
                .accessDeniedHandler(accessDeniedHandler)
        }
    }

    /** 권한 판정보다 먼저 JWT를 인증하고 미인증 보호 API는 공통 401로 응답하게 한다. */
    override fun configure(http: HttpSecurity) {
        http.addFilterBefore(userAccessTokenFilter, AuthorizationFilter::class.java)
    }
}
