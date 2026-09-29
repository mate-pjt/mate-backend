package kr.co.mate.mate_api.global.config

import org.springframework.boot.health.autoconfigure.contributor.ConditionalOnEnabledHealthIndicator
import org.springframework.boot.mail.health.MailHealthIndicator
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.mail.javamail.JavaMailSenderImpl

/** dev의 Mailpit SMTP 연결 상태를 별도 `mail` health group에서 검사한다. */
@Configuration(proxyBeanMethods = false)
@Profile("dev")
class MailHealthConfiguration {
    /**
     * @param mailSender dev에서 허용된 Mailpit 연결 설정을 가진 발송기
     * @return 실제 SMTP 연결 검사. 메일 전송 없이 검사하며 liveness/readiness에는 포함하지 않는다.
     */
    @Bean(name = ["smtpHealthIndicator", "mailHealthIndicator"])
    @ConditionalOnEnabledHealthIndicator("mail")
    fun smtpHealthIndicator(mailSender: JavaMailSenderImpl): MailHealthIndicator = MailHealthIndicator(mailSender)
}
