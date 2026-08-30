package kr.co.mate.mate_api.adapter.out.mail.notificationemail

import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailVerificationMailPort
import kr.co.mate.mate_api.application.port.out.notificationemail.SendNotificationEmailVerificationMailCommand
import kr.co.mate.mate_api.global.config.properties.NotificationEmailProperties
import org.springframework.mail.SimpleMailMessage
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.stereotype.Component

/** 대체 이메일 확인용 네 자리 코드를 수명이 드러나는 일반 텍스트 메일로 발송한다. */
@Component
class NotificationEmailVerificationJavaMailAdapter(
    private val mailSender: JavaMailSender,
    private val properties: NotificationEmailProperties,
) : NotificationEmailVerificationMailPort {
    override fun send(command: SendNotificationEmailVerificationMailCommand) {
        mailSender.send(
            SimpleMailMessage().apply {
                from = properties.from
                setTo(command.recipient.value)
                subject = "[Mate] 알림 수신 이메일 인증번호"
                text = "인증번호는 ${command.code}입니다. 3분 안에 입력해 주세요."
            },
        )
    }
}
