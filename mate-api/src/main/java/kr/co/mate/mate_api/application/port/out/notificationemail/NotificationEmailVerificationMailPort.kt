package kr.co.mate.mate_api.application.port.out.notificationemail

import kr.co.mate.mate_api.domain.common.vo.Email

/** 사용자가 확인할 네 자리 인증번호를 대상 이메일로 전달한다. */
fun interface NotificationEmailVerificationMailPort {
    fun send(command: SendNotificationEmailVerificationMailCommand)
}

class SendNotificationEmailVerificationMailCommand(
    val recipient: Email,
    val code: String,
) {
    override fun toString(): String = "SendNotificationEmailVerificationMailCommand(secrets=[REDACTED])"
}
