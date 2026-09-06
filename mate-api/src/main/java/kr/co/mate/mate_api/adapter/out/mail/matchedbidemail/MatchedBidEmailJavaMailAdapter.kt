package kr.co.mate.mate_api.adapter.out.mail.matchedbidemail

import jakarta.mail.Session
import jakarta.mail.internet.MimeMessage
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailReason
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailResult
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPayload
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailSendOutcome
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.MimeMessageHelper
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.util.Date

/** 기존 JavaMailSender의 연결·timeout 설정을 재사용한다. 기능 properties를 bean 생성 의존성으로 요구하지 않는다. */
@Component
class MatchedBidEmailJavaMailAdapter(
    private val sender: JavaMailSender,
    private val renderer: MatchedBidEmailRenderer,
    private val classifier: MatchedBidEmailSmtpOutcomeClassifier,
    private val clock: Clock,
) : MatchedBidEmailMailPort {
    override fun send(
        payload: MatchedBidEmailPayload,
        maxMimeBytes: Long,
    ): MatchedBidEmailMailResult {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "메일 제출은 저장 transaction 밖에서 수행해야 합니다." }
        require(maxMimeBytes > 0)
        val message =
            try {
                // 고정된 추천으로 일반 글·HTML 두 본문을 만들고 발신·수신 정보와 합쳐 전체 메일을 구성한다.
                val body = renderer.render(payload)
                val mime = sender.createMimeMessage()
                val helper = MimeMessageHelper(mime, MimeMessageHelper.MULTIPART_MODE_MIXED, "UTF-8")
                helper.setFrom(payload.from.value)
                helper.setTo(payload.recipient.value)
                helper.setSubject(body.subject)
                helper.setText(body.text, body.html)
                mime.sentDate = Date.from(clock.instant())
                mime.saveChanges()
                // 전송 형태로 인코딩한 전체 메일의 실제 크기를 확인한다.
                val bytes = ByteArrayOutputStream().also { mime.writeTo(it) }.toByteArray()
                if (bytes.size.toLong() > maxMimeBytes) {
                    return MatchedBidEmailMailResult(
                        MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED,
                        MatchedBidEmailMailReason.MIME_TOO_LARGE,
                    )
                }
                EncodedMessage(mime.session, bytes)
            } catch (_: Exception) {
                // 아직 외부 호출 전이므로 MIME 생성 실패는 접수되지 않은 영구 실패다.
                return MatchedBidEmailMailResult(
                    MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED,
                    MatchedBidEmailMailReason.MIME_RENDERING_FAILED,
                )
            }
        // 크기를 확인한 동일 메시지를 메일 서버에 한 번 제출하고, 응답·실패 근거로 접수 결과를 구별한다.
        return try {
            sender.send(message)
            MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.ACCEPTED)
        } catch (error: Exception) {
            MatchedBidEmailMailResult(classifier.classify(error, payload.recipient))
        }
    }

    /** 측정한 MIME 본문·경계·Message-ID를 유지한다. Spring의 재저장으로 인코딩 크기가 달라지지 않게 한다. */
    private class EncodedMessage(
        session: Session,
        bytes: ByteArray,
    ) : MimeMessage(session, ByteArrayInputStream(bytes)) {
        /** 이미 인코딩한 불변 메일이므로 전송 직전 saveChanges에서도 새 경계나 ID를 만들지 않는다. */
        override fun saveChanges() = Unit
    }
}
