package kr.co.mate.mate_api.global.security

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.ObjectMapper

/** 사용자 access JWT 보안 구성요소를 application use case 경계에 맞춰 조립한다. */
@Configuration
class UserApiSecurityConfiguration {
    @Bean
    fun securityErrorResponseWriter(objectMapper: ObjectMapper): SecurityErrorResponseWriter = SecurityErrorResponseWriter(objectMapper)

    @Bean
    fun userAuthenticationEntryPoint(responseWriter: SecurityErrorResponseWriter): UserAuthenticationEntryPoint =
        UserAuthenticationEntryPoint(responseWriter)

    @Bean
    fun userAccessDeniedHandler(responseWriter: SecurityErrorResponseWriter): UserAccessDeniedHandler =
        UserAccessDeniedHandler(responseWriter)

    @Bean
    fun userAccessTokenFilter(
        useCase: AccessAuthenticationUseCase,
        responseWriter: SecurityErrorResponseWriter,
    ): UserAccessTokenFilter = UserAccessTokenFilter(useCase, responseWriter)

    /** JWT filter가 servlet filter로 중복 등록되지 않고 Security chain 안에서만 한 번 실행되게 한다. */
    @Bean
    fun userAccessTokenFilterRegistration(filter: UserAccessTokenFilter): FilterRegistrationBean<UserAccessTokenFilter> =
        FilterRegistrationBean(filter).apply { isEnabled = false }

    @Bean
    fun userApiSecurityConfigurer(
        filter: UserAccessTokenFilter,
        entryPoint: UserAuthenticationEntryPoint,
        accessDeniedHandler: UserAccessDeniedHandler,
    ): UserApiSecurityConfigurer = UserApiSecurityConfigurer(filter, entryPoint, accessDeniedHandler)
}
