package kr.co.mate.mate_api.global.security

import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer

/**
 * 도메인 또는 API 영역별 URL 인가 규칙을 등록하는 확장 지점이다.
 *
 * SecurityConfig가 모든 requestMatcher를 직접 알지 않게 하고,
 * 각 도메인/영역이 자기 경로의 접근 정책을 스스로 소유하게 만든다.
 */
interface DomainAuthorizationConfigurer {
    fun configureAuthorization(auth: AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry)
}
