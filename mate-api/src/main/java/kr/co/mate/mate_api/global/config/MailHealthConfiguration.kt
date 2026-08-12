package kr.co.mate.mate_api.global.config

import org.springframework.boot.health.autoconfigure.contributor.ConditionalOnEnabledHealthIndicator
import org.springframework.boot.mail.health.MailHealthIndicator
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.mail.javamail.JavaMailSenderImpl

/**
 * dev/prod의 표준 MailHealthIndicator를 mail health group과 이름이 겹치지 않는 contributor로 등록한다.
 *
 * Spring Boot 4는 health group과 contributor가 같은 이름이면 기동을 거부한다. 기본 auto-configuration이
 * 중복 indicator를 만들지 않도록 표준 bean 이름을 alias로 유지하면서 contributor 이름은 `smtp`로 분리한다.
 */
@Configuration(proxyBeanMethods = false)
@Profile("dev", "prod")
class MailHealthConfiguration {
    /** 기존 JavaMailSender의 실제 SMTP 연결 검사를 그대로 사용한다. */
    @Bean(name = ["smtpHealthIndicator", "mailHealthIndicator"])
    @ConditionalOnEnabledHealthIndicator("mail")
    fun smtpHealthIndicator(mailSender: JavaMailSenderImpl): MailHealthIndicator = MailHealthIndicator(mailSender)
}
