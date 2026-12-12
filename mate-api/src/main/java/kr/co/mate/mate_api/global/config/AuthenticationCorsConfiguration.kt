package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.AdminAuthProperties
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.security.AuthenticationCorsProcessor
import kr.co.mate.mate_api.global.security.SecurityErrorResponseWriter
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource
import org.springframework.web.filter.CorsFilter
import tools.jackson.databind.ObjectMapper

/** 브라우저가 인증 API와 access JWT 보호 API를 호출할 수 있도록 사용자 API CORS 계약을 적용한다. */
@Configuration
@EnableConfigurationProperties(AuthenticationHttpProperties::class, AdminAuthProperties::class)
class AuthenticationCorsConfiguration {
    /**
     * 허용된 프론트가 쿠키를 포함해 사용자 API를 호출할 수 있는 CORS 정책을 만든다.
     * @param properties 브라우저 요청을 허용할 프론트 Origin 목록을 가진 인증 HTTP 설정
     * @param adminProperties 관리자 화면 주소를 가진 관리자 로그인 설정. 관리자 API에는 이 주소만 허용한다.
     * @return 사용자 API 경로에 표준 메서드와 인증·멱등 헤더를 허용하고 Retry-After를 노출하는 설정
     */
    @Bean
    fun corsConfigurationSource(
        properties: AuthenticationHttpProperties,
        adminProperties: AdminAuthProperties = AdminAuthProperties(),
    ): CorsConfigurationSource {
        val configuration = CorsConfiguration()
        configuration.allowedOrigins = properties.allowedFrontendOrigins
        configuration.allowedMethods =
            listOf(
                HttpMethod.GET.name(),
                HttpMethod.POST.name(),
                HttpMethod.PUT.name(),
                HttpMethod.PATCH.name(),
                HttpMethod.DELETE.name(),
                HttpMethod.OPTIONS.name(),
            )
        configuration.allowedHeaders = listOf(HttpHeaders.CONTENT_TYPE, HttpHeaders.AUTHORIZATION, "Idempotency-Key")
        configuration.allowCredentials = true
        configuration.exposedHeaders = listOf(HttpHeaders.RETRY_AFTER)
        // 관리자 API는 브라우저 쿠키로 인증하므로 관리자 화면 주소만 허용한다. 사용자 프론트 주소가 관리자 응답을 읽지 못하게 한다.
        // 관리자 로그인이 꺼져(주소가 없어) 있으면 어떤 브라우저 주소도 허용하지 않는다. 서버 간 내부 토큰 호출은 CORS와 무관하다.
        val adminConfiguration =
            CorsConfiguration(configuration).apply {
                allowedOrigins = listOfNotNull(adminProperties.adminOrigin)
            }
        return UrlBasedCorsConfigurationSource().apply {
            registerCorsConfiguration("/api/v1/admin/**", adminConfiguration)
            registerCorsConfiguration("/api/v1/**", configuration)
        }
    }

    /** Security chain의 CORS 거부도 MVC 오류와 같은 CommonResponse shape로 작성한다. */
    @Bean
    fun authenticationCorsProcessor(objectMapper: ObjectMapper): AuthenticationCorsProcessor =
        AuthenticationCorsProcessor(SecurityErrorResponseWriter(objectMapper))

    /** Spring Security가 exact-origin 설정과 공통 오류 processor를 함께 사용하는 CORS filter를 제공한다. */
    @Bean(name = ["corsFilter"])
    fun authenticationCorsFilter(
        corsConfigurationSource: CorsConfigurationSource,
        processor: AuthenticationCorsProcessor,
    ): CorsFilter = CorsFilter(corsConfigurationSource).apply { setCorsProcessor(processor) }

    /** CORS filter가 servlet container와 Security chain에 중복 등록되지 않게 한다. */
    @Bean
    fun authenticationCorsFilterRegistration(
        @Qualifier("corsFilter") filter: CorsFilter,
    ): FilterRegistrationBean<CorsFilter> = FilterRegistrationBean(filter).apply { isEnabled = false }
}
