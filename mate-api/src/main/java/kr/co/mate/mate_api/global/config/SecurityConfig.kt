package kr.co.mate.mate_api.global.config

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

@Configuration
@EnableWebSecurity
@Import(InternalApiSecurityConfiguration::class)
class SecurityConfig {
    @Bean
    fun securityFilterChain(
        http: HttpSecurity,
        internalApiSecurityConfigurer: InternalApiSecurityConfigurer,
        userApiSecurityConfigurerProvider: ObjectProvider<UserApiSecurityConfigurer>,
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
        http
            .authorizeHttpRequests { auth ->
                // 도메인/영역별 접근 정책은 각 configurer가 소유하게 해서 SecurityConfig 비대화를 막는다.
                domainAuthorizationConfigurers.forEach { it.configureAuthorization(auth) }

                auth
                    .requestMatchers(
                        HttpMethod.GET,
                        "/api/v1/auth/oauth/google/authorizations",
                        "/api/v1/auth/oauth/google/callback",
                        "/api/v1/auth/social-signups/current",
                    ).permitAll()
                    .requestMatchers(
                        HttpMethod.POST,
                        "/api/v1/auth/social-signups",
                        "/api/v1/auth/oauth/google/session-completions",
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
