package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.security.AdminSessionFilter
import kr.co.mate.mate_api.global.security.DomainAuthorizationConfigurer
import kr.co.mate.mate_api.global.security.InternalApiSecurityConfiguration
import kr.co.mate.mate_api.global.security.InternalApiSecurityConfigurer
import kr.co.mate.mate_api.global.security.UserApiSecurityConfigurer
import org.springframework.beans.factory.ObjectProvider
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.security.config.Customizer
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.intercept.AuthorizationFilter

@Configuration
@EnableWebSecurity
@Import(InternalApiSecurityConfiguration::class)
class SecurityConfig {
    /**
     * internal·admin·user API 보안과 공개 HTTP 경계를 하나의 stateless filter chain으로 조립한다.
     *
     * @param http Spring Security HTTP 정책 builder
     * @param internalApiSecurityConfigurer internal token 인증 설정
     * @param userApiSecurityConfigurerProvider 사용자 access JWT 인증 설정 공급자
     * @param adminSessionFilterProvider 관리자 세션 쿠키 인증 filter 공급자
     * @param domainAuthorizationConfigurers 도메인별 request authorization 규칙
     * @return 공개 경로와 인증 경로가 확정된 application 보안 filter chain
     */
    @Bean
    fun securityFilterChain(
        http: HttpSecurity,
        internalApiSecurityConfigurer: InternalApiSecurityConfigurer,
        userApiSecurityConfigurerProvider: ObjectProvider<UserApiSecurityConfigurer>,
        adminSessionFilterProvider: ObjectProvider<AdminSessionFilter>,
        domainAuthorizationConfigurers: List<DomainAuthorizationConfigurer>,
    ): SecurityFilterChain {
        http
            .csrf { it.disable() }
            .cors(Customizer.withDefaults())
            .sessionManagement { session ->
                session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
            }.formLogin { it.disable() }
            .httpBasic { it.disable() }
            .with(internalApiSecurityConfigurer, Customizer.withDefaults())
        userApiSecurityConfigurerProvider.ifAvailable { http.with(it, Customizer.withDefaults()) }
        adminSessionFilterProvider.ifAvailable { http.addFilterBefore(it, AuthorizationFilter::class.java) }
        http
            .authorizeHttpRequests { auth ->
                // 도메인/영역별 접근 정책은 각 configurer가 소유하게 해서 SecurityConfig 비대화를 막는다.
                domainAuthorizationConfigurers.forEach { it.configureAuthorization(auth) }

                auth
                    .requestMatchers(
                        HttpMethod.GET,
                        "/api/v1/auth/oauth/google/authorizations",
                        "/api/v1/auth/oauth/naver/authorizations",
                        "/api/v1/auth/oauth/google/callback",
                        "/api/v1/auth/oauth/naver/callback",
                        "/api/v1/auth/social-signups/current",
                    ).permitAll()
                    .requestMatchers(
                        HttpMethod.POST,
                        "/api/v1/auth/social-signups",
                        "/api/v1/auth/oauth/google/session-completions",
                        "/api/v1/auth/oauth/naver/session-completions",
                        "/api/v1/auth/token/refresh",
                        "/api/v1/auth/logout",
                        "/api/v1/company-membership-invitations/preview",
                    ).permitAll()
                    .requestMatchers(
                        "/actuator/health",
                        "/actuator/health/liveness",
                        "/actuator/health/readiness",
                        "/actuator/info",
                    ).permitAll()
                    // 브라우저 WebSocket handshake에는 임의 Authorization header를 넣을 수 없어 STOMP CONNECT에서 인증한다.
                    .requestMatchers(HttpMethod.GET, "/ws/v1/notifications")
                    .permitAll()
                    .requestMatchers("/swagger-ui/**", "/v3/api-docs/**")
                    .permitAll()
                    .anyRequest()
                    .authenticated()
            }

        return http.build()
    }

    @Bean
    fun passwordEncoder(): PasswordEncoder = BCryptPasswordEncoder()
}
