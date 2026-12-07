package kr.co.mate.mate_api.global.security

import kr.co.mate.mate_api.application.port.input.adminauth.AdminSessionUseCase
import kr.co.mate.mate_api.global.config.properties.AdminAuthProperties
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** 관리자 세션 filter를 application use case에 연결해 조립한다. */
@Configuration
class AdminSessionSecurityConfiguration {
    @Bean
    fun adminSessionFilter(
        useCase: AdminSessionUseCase,
        adminProperties: AdminAuthProperties,
        httpProperties: AuthenticationHttpProperties,
        responseWriter: SecurityErrorResponseWriter,
    ): AdminSessionFilter = AdminSessionFilter(useCase, adminProperties, httpProperties, responseWriter)

    /** 관리자 세션 filter가 servlet filter로 중복 등록되지 않고 Security chain 안에서만 한 번 실행되게 한다. */
    @Bean
    fun adminSessionFilterRegistration(filter: AdminSessionFilter): FilterRegistrationBean<AdminSessionFilter> =
        FilterRegistrationBean(filter).apply { isEnabled = false }
}
