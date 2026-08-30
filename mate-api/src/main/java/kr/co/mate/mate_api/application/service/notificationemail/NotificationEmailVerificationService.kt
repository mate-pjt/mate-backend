package kr.co.mate.mate_api.application.service.notificationemail

import kr.co.mate.mate_api.application.port.input.notificationemail.ConfirmNotificationEmailVerificationCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.ConfirmNotificationEmailVerificationUseCase
import kr.co.mate.mate_api.application.port.input.notificationemail.NotificationEmailSettingResult
import kr.co.mate.mate_api.application.port.input.notificationemail.NotificationEmailVerificationResult
import kr.co.mate.mate_api.application.port.input.notificationemail.ResendNotificationEmailVerificationCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.ResendNotificationEmailVerificationUseCase
import kr.co.mate.mate_api.application.port.input.notificationemail.StartNotificationEmailVerificationCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.StartNotificationEmailVerificationUseCase
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailVerificationMailPort
import kr.co.mate.mate_api.application.port.out.notificationemail.SendNotificationEmailVerificationMailCommand
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NotificationEmailErrorCode
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/** 짧은 DB 준비 transaction과 외부 SMTP 호출을 분리해 이메일 인증 흐름을 조율한다. */
@Service
class NotificationEmailVerificationService(
    private val transactions: NotificationEmailVerificationTransactionService,
    private val mail: NotificationEmailVerificationMailPort,
) : StartNotificationEmailVerificationUseCase,
    ResendNotificationEmailVerificationUseCase,
    ConfirmNotificationEmailVerificationUseCase {
    private val log = LoggerFactory.getLogger(NotificationEmailVerificationService::class.java)

    override fun start(command: StartNotificationEmailVerificationCommand): NotificationEmailVerificationResult =
        deliver(transactions.prepareStart(command.accountId, command.targetEmail))

    override fun resend(command: ResendNotificationEmailVerificationCommand): NotificationEmailVerificationResult =
        deliver(transactions.prepareResend(command.accountId, command.verificationId))

    override fun confirm(command: ConfirmNotificationEmailVerificationCommand): NotificationEmailSettingResult =
        when (val outcome = transactions.confirm(command.accountId, command.verificationId, command.code)) {
            is NotificationEmailConfirmationOutcome.Verified -> outcome.setting
            NotificationEmailConfirmationOutcome.Invalid -> throw MateException(NotificationEmailErrorCode.VERIFICATION_INVALID)
            NotificationEmailConfirmationOutcome.Expired -> throw MateException(NotificationEmailErrorCode.VERIFICATION_EXPIRED)
            NotificationEmailConfirmationOutcome.AttemptsExceeded ->
                throw MateException(NotificationEmailErrorCode.VERIFICATION_ATTEMPTS_EXCEEDED)
        }

    /** DB commit 뒤 SMTP를 호출하고, 실패 시 같은 ID만 정리해 더 최신 challenge를 지우지 않는다. */
    private fun deliver(prepared: PreparedNotificationEmailVerification): NotificationEmailVerificationResult {
        try {
            mail.send(SendNotificationEmailVerificationMailCommand(prepared.targetEmail, prepared.code))
        } catch (exception: Exception) {
            AppLog.error(
                log,
                "NOTIFICATION_EMAIL_VERIFICATION_MAIL_FAILED",
                "verificationId=${prepared.verificationId} exceptionType=${exception.javaClass.simpleName}",
            )
            try {
                transactions.discardUndelivered(prepared.accountId, prepared.verificationId)
            } catch (cleanupException: Exception) {
                AppLog.error(
                    log,
                    "NOTIFICATION_EMAIL_VERIFICATION_CLEANUP_FAILED",
                    "verificationId=${prepared.verificationId} exceptionType=${cleanupException.javaClass.simpleName}",
                )
            }
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
        return NotificationEmailVerificationResult(
            verificationId = prepared.verificationId,
            expiresAt = prepared.expiresAt,
            resendAvailableAt = prepared.resendAvailableAt,
        )
    }
}
