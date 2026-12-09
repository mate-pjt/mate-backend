package kr.co.mate.mate_api.global.security

import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer
import org.springframework.security.web.access.intercept.AuthorizationFilter

internal const val INTERNAL_MAIL_HEALTH_PATH = "/actuator/health/mail"

/**
 * internal API 경로의 보안 정책을 소유한다.
 *
 * 경로, 권한 이름, filter 등록 위치를 이 configurer에 모아 두면 SecurityConfig가 커지지 않고,
 * 이후 admin/user/internal처럼 영역별 보안 정책을 같은 방식으로 분리할 수 있다.
 */
class InternalApiSecurityConfigurer(
    private val internalApiTokenFilter: InternalApiTokenFilter,
) : AbstractHttpConfigurer<InternalApiSecurityConfigurer, HttpSecurity>(),
    DomainAuthorizationConfigurer {
    override fun configure(http: HttpSecurity) {
        http.addFilterBefore(internalApiTokenFilter, AuthorizationFilter::class.java)
    }

    override fun configureAuthorization(auth: AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry) {
        // 좁은 경로부터 등록한다. 관리자 API는 내부 토큰 또는 관리자 세션으로, 관리자 계정 관리는 내부 토큰 또는 최고 관리자만 쓴다.
        auth
            .requestMatchers(
                HttpMethod.POST,
                "/api/v1/admin/auth/login",
                "/api/v1/admin/auth/initial-password",
                "/api/v1/admin/auth/logout",
            ).permitAll()
            .requestMatchers("/api/v1/admin/me", "/api/v1/admin/me/**")
            .hasRole(ADMIN_ROLE)
            .requestMatchers("/api/v1/admin/admin-accounts", "/api/v1/admin/admin-accounts/**")
            .hasAnyRole(INTERNAL_API_ROLE, SUPER_ADMIN_ROLE)
            .requestMatchers(INTERNAL_API_PATTERN, INTERNAL_MAIL_HEALTH_PATH)
            .hasRole(INTERNAL_API_ROLE)
            .requestMatchers(ADMIN_API_PATTERN)
            .hasAnyRole(INTERNAL_API_ROLE, ADMIN_ROLE)
    }

    companion object {
        private const val INTERNAL_API_PATTERN = "/internal/**"
        private const val ADMIN_API_PATTERN = "/api/v1/admin/**"
        private const val INTERNAL_API_ROLE = "INTERNAL_API"
        private const val ADMIN_ROLE = "ADMIN"
        private const val SUPER_ADMIN_ROLE = "SUPER_ADMIN"
    }
}
