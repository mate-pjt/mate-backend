package kr.co.mate.mate_api.global.config

import org.springframework.boot.health.autoconfigure.contributor.ConditionalOnEnabledHealthIndicator
import org.springframework.boot.mail.health.MailHealthIndicator
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.mail.javamail.JavaMailSenderImpl

/** dev/prod SMTP 연결 상태를 별도 `mail` health group에서 검사하는 공통 메일 운영 설정이다. */
@Configuration(proxyBeanMethods = false)
@Profile("dev", "prod")
class MailHealthConfiguration {
    /** 기존 JavaMailSender의 실제 SMTP 연결 검사를 `smtp` contributor로 제공한다. */
    @Bean(name = ["smtpHealthIndicator", "mailHealthIndicator"])
    @ConditionalOnEnabledHealthIndicator("mail")
    fun smtpHealthIndicator(mailSender: JavaMailSenderImpl): MailHealthIndicator = MailHealthIndicator(mailSender)
}
