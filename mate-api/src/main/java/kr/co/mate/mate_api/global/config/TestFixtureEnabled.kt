package kr.co.mate.mate_api.global.config

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Profile

/**
 * 테스트 서버 전용 가짜 회사 기능(가짜 외부 기관 응답, 시나리오 조회 API)을 켜는 조건이다.
 *
 * 테스트 서버(dev 프로필)이면서 prod 프로필이 아니고 `mate.test-fixtures.enabled=true`일 때만 bean을 만든다.
 * 설정값은 application-dev.yml에서만 켠다. 운영 서버(prod)나 자동화 테스트(test)에서는 설정값을 잘못 넣어도 켜지지 않는다.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@Profile("dev & !prod")
@ConditionalOnProperty(prefix = "mate.test-fixtures", name = ["enabled"], havingValue = "true")
annotation class TestFixtureEnabled
