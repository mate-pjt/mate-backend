package kr.co.mate.mate_api.application.port.input.notificationemail

import kr.co.mate.mate_api.domain.common.vo.Email
import java.time.OffsetDateTime
import java.util.UUID

/** 대체 이메일로 새 인증번호를 발송한다. */
fun interface StartNotificationEmailVerificationUseCase {
    fun start(command: StartNotificationEmailVerificationCommand): NotificationEmailVerificationResult
}

/** 현재 인증 대상에 새 인증번호를 재발송한다. */
fun interface ResendNotificationEmailVerificationUseCase {
    fun resend(command: ResendNotificationEmailVerificationCommand): NotificationEmailVerificationResult
}

/** 제출한 인증번호를 확인하고 검증된 이메일을 현재 수신처로 선택한다. */
fun interface ConfirmNotificationEmailVerificationUseCase {
    fun confirm(command: ConfirmNotificationEmailVerificationCommand): NotificationEmailSettingResult
}

data class StartNotificationEmailVerificationCommand(
    val accountId: Long,
    val targetEmail: Email,
) {
    override fun toString(): String = "StartNotificationEmailVerificationCommand(accountId=$accountId, targetEmail=[REDACTED])"
}

data class ResendNotificationEmailVerificationCommand(
    val accountId: Long,
    val verificationId: UUID,
)

class ConfirmNotificationEmailVerificationCommand(
    val accountId: Long,
    val verificationId: UUID,
    val code: String,
) {
    override fun toString(): String =
        "ConfirmNotificationEmailVerificationCommand(accountId=$accountId, verificationId=$verificationId, code=[REDACTED])"
}

data class NotificationEmailVerificationResult(
    val verificationId: UUID,
    val expiresAt: OffsetDateTime,
    val resendAvailableAt: OffsetDateTime,
)
