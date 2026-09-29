package kr.co.mate.mate_api.adapter.out.mail.notificationemail

import kr.co.mate.mate_api.adapter.out.mail.transport.MailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.MimeMailComposer
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailVerificationMailPort
import kr.co.mate.mate_api.application.port.out.notificationemail.SendNotificationEmailVerificationMailCommand
import kr.co.mate.mate_api.global.config.properties.NotificationEmailProperties
import org.springframework.stereotype.Component

/** 대체 이메일 확인용 네 자리 코드 본문을 작성하고 공통 전송 경계에 제출한다. */
@Component
class NotificationEmailVerificationMailAdapter(
    private val transport: MailTransport,
    private val composer: MimeMailComposer,
    private val properties: NotificationEmailProperties,
) : NotificationEmailVerificationMailPort {
    /**
     * @param command 이번 인증 요청에서 확정된 수신 주소와 인증번호
     * MIME 작성과 전송 실패는 원문·cause 없는 예외로 전달해 기존 호출자가 인증 요청을 정리하도록 한다.
     */
    override fun send(command: SendNotificationEmailVerificationMailCommand) {
        val message =
            composer.compose(
                from = properties.from,
                recipient = command.recipient.value,
                subject = "[Mate] 알림 수신 이메일 인증번호",
                text = "인증번호는 ${command.code}입니다. 3분 안에 입력해 주세요.",
            )
        transport.submit(message).requireAccepted()
    }
}
