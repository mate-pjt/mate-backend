package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.adapter.out.mail.transport.SesMailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.SesOutcomeClassifier
import kr.co.mate.mate_api.adapter.out.mail.transport.SmtpMailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.SmtpOutcomeClassifier
import kr.co.mate.mate_api.global.config.properties.SesMailProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.mail.javamail.JavaMailSender
import software.amazon.awssdk.services.sesv2.SesV2Client

/** 환경에 맞는 전송 구현만 등록한다. 프로필 혼용은 런타임 시작 검증이 거절하며 운영에 SMTP 대체 경로를 두지 않는다. */
@Configuration(proxyBeanMethods = false)
class MailTransportConfiguration {
    /**
     * @param sender 비운영 런타임 경계가 허용한 Mailpit 또는 테스트 SMTP 발송기
     * @return dev/test에서만 사용하는 SMTP 전송 구현
     */
    @Bean
    @Profile("dev", "test")
    fun smtpMailTransport(sender: JavaMailSender): SmtpMailTransport = SmtpMailTransport(sender, SmtpOutcomeClassifier())

    /**
     * @param client SES 설정이 생성·종료하는 운영 singleton client
     * @param properties 시작 시 검증한 SES 리전과 configuration set
     * @return prod에서만 사용하는 SES 전송 구현. client나 필수 설정이 없으면 bean 생성에 실패한다.
     */
    @Bean
    @Profile("prod")
    fun sesMailTransport(
        client: SesV2Client,
        properties: SesMailProperties,
    ): SesMailTransport = SesMailTransport(client, properties, SesOutcomeClassifier())
}
