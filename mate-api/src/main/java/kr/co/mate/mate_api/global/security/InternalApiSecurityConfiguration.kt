package kr.co.mate.mate_api.global.security

import kr.co.mate.mate_api.global.config.properties.InternalApiProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * 내부 API 보안에 필요한 bean을 한 곳에서 조립한다.
 *
 * SecurityConfig는 전체 보안 뼈대만 담당하고, internal API 전용 세부 구성은 이 패키지가 소유한다.
 */
@Configuration
@EnableConfigurationProperties(InternalApiProperties::class)
class InternalApiSecurityConfiguration {
    @Bean
    fun internalApiTokenFilter(properties: InternalApiProperties): InternalApiTokenFilter = InternalApiTokenFilter(properties)

    @Bean
    fun internalApiSecurityConfigurer(internalApiTokenFilter: InternalApiTokenFilter): InternalApiSecurityConfigurer =
        InternalApiSecurityConfigurer(internalApiTokenFilter)
}
