package kr.co.mate.mate_api.adapter.out.mail.transport

import jakarta.mail.Session
import jakarta.mail.internet.MimeMessage
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.mail.javamail.JavaMailSender
import java.io.ByteArrayInputStream

/** 기존 JavaMailSender의 연결·timeout 설정과 자원 해제를 사용해 확정된 MIME을 SMTP로 제출한다. */
class SmtpMailTransport(
    private val sender: JavaMailSender,
    private val classifier: SmtpOutcomeClassifier,
) : MailTransport {
    private val logger = LoggerFactory.getLogger(SmtpMailTransport::class.java)

    /** Spring의 전송 전 saveChanges가 측정한 MIME을 재인코딩하지 않도록 저장 완료 메시지를 사용한다. */
    override fun submit(message: PreparedMail): MailSubmissionResult {
        val outcome =
            try {
                val encoded = EncodedMessage(sender.createMimeMessage().session, message.copyMimeBytes())
                sender.send(encoded)
                MailSubmissionOutcome.ACCEPTED
            } catch (error: Exception) {
                classifier.classify(error, message.recipient)
            }
        val reason =
            when (outcome) {
                MailSubmissionOutcome.ACCEPTED -> null
                MailSubmissionOutcome.TEMPORARY_NOT_ACCEPTED -> MailSubmissionReason.SMTP_TEMPORARY_REJECTION
                MailSubmissionOutcome.PERMANENT_NOT_ACCEPTED -> MailSubmissionReason.SMTP_PERMANENT_REJECTION
                MailSubmissionOutcome.UNKNOWN -> MailSubmissionReason.SMTP_RESULT_UNKNOWN
            }
        if (reason != null) {
            AppLog.warn(logger, "MAIL_SUBMISSION_FAILED", "transport=SMTP outcome=$outcome reason=$reason")
        }
        return MailSubmissionResult(outcome, reason)
    }

    /** 전송 준비 시 다시 저장해도 이미 크기를 확인한 본문·경계·Message-ID를 유지한다. */
    private class EncodedMessage(
        session: Session,
        bytes: ByteArray,
    ) : MimeMessage(session, ByteArrayInputStream(bytes)) {
        /** 저장 완료 MIME이므로 Spring의 전송 직전 콜백에서 새 경계나 ID를 생성하지 않는다. */
        override fun saveChanges() = Unit
    }
}
