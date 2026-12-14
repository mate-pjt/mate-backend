package kr.co.mate.mate_api.adapter.out.mail.matchedbidemail

import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionOutcome
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionReason
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionResult
import kr.co.mate.mate_api.adapter.out.mail.transport.MailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.MimeMailComposer
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailReason
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailResult
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPayload
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailSendOutcome
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronizationManager

/** 확정된 추천 본문을 크기 검사한 뒤 전송 경계에 넘긴다. 기능 properties를 bean 생성 의존성으로 요구하지 않는다. */
@Component
class MatchedBidEmailMailAdapter(
    private val transport: MailTransport,
    private val renderer: MatchedBidEmailRenderer,
    private val composer: MimeMailComposer,
) : MatchedBidEmailMailPort {
    /** transaction 검사와 크기 검사는 이 기능에만 적용하고 공통 전송 경계에 확장하지 않는다. */
    override fun send(
        payload: MatchedBidEmailPayload,
        maxMimeBytes: Long,
    ): MatchedBidEmailMailResult {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "메일 제출은 저장 transaction 밖에서 수행해야 합니다." }
        require(maxMimeBytes > 0)
        val message =
            try {
                // 고정된 추천으로 두 본문을 작성하고 전송에 사용할 전체 MIME을 한 번 확정한다.
                val body = renderer.render(payload)
                composer.compose(payload.from.value, payload.recipient.value, body.subject, body.text, body.html, body.banner)
            } catch (_: Exception) {
                return MatchedBidEmailMailResult(
                    MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED,
                    MatchedBidEmailMailReason.MIME_RENDERING_FAILED,
                )
            }
        if (message.sizeBytes > maxMimeBytes) {
            return MatchedBidEmailMailResult(
                MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED,
                MatchedBidEmailMailReason.MIME_TOO_LARGE,
            )
        }
        // 측정한 bytes를 재작성하지 않고 한 번 제출한 뒤 기존 업무 결과로 옮긴다.
        return toMailResult(transport.submit(message))
    }

    /** 전송 기술의 안전한 사유를 저장 가능한 기존 업무 사유로 옮긴다. 여기서 재시도 여부는 판단하지 않는다. */
    private fun toMailResult(result: MailSubmissionResult): MatchedBidEmailMailResult =
        MatchedBidEmailMailResult(
            outcome =
                when (result.outcome) {
                    MailSubmissionOutcome.ACCEPTED -> MatchedBidEmailSendOutcome.ACCEPTED
                    MailSubmissionOutcome.TEMPORARY_NOT_ACCEPTED -> MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED
                    MailSubmissionOutcome.PERMANENT_NOT_ACCEPTED -> MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED
                    MailSubmissionOutcome.UNKNOWN -> MatchedBidEmailSendOutcome.UNKNOWN
                },
            reason =
                when (result.reason) {
                    null -> null
                    MailSubmissionReason.SMTP_TEMPORARY_REJECTION -> MatchedBidEmailMailReason.SMTP_TEMPORARY_REJECTION
                    MailSubmissionReason.SMTP_PERMANENT_REJECTION -> MatchedBidEmailMailReason.SMTP_PERMANENT_REJECTION
                    MailSubmissionReason.SMTP_RESULT_UNKNOWN -> MatchedBidEmailMailReason.SMTP_RESULT_UNKNOWN
                    MailSubmissionReason.SES_THROTTLED -> MatchedBidEmailMailReason.SES_THROTTLED
                    MailSubmissionReason.SES_INPUT_REJECTED -> MatchedBidEmailMailReason.SES_INPUT_REJECTED
                    MailSubmissionReason.SES_ACCESS_DENIED -> MatchedBidEmailMailReason.SES_ACCESS_DENIED
                    MailSubmissionReason.SES_CONFIGURATION_REJECTED -> MatchedBidEmailMailReason.SES_CONFIGURATION_REJECTED
                    MailSubmissionReason.SES_SENDING_DISABLED -> MatchedBidEmailMailReason.SES_SENDING_DISABLED
                    MailSubmissionReason.SES_LIMIT_EXCEEDED -> MatchedBidEmailMailReason.SES_LIMIT_EXCEEDED
                    MailSubmissionReason.SES_RESULT_UNKNOWN -> MatchedBidEmailMailReason.SES_RESULT_UNKNOWN
                },
        )
}
