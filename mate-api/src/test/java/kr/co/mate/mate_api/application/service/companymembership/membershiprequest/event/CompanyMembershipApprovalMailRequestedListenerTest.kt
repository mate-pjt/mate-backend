package kr.co.mate.mate_api.application.service.companymembership.membershiprequest.event

import jakarta.mail.Session
import jakarta.mail.internet.MimeMessage
import kr.co.mate.mate_api.adapter.out.mail.companymembership.CompanyMembershipApprovalMailAdapter
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionOutcome
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionReason
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionResult
import kr.co.mate.mate_api.adapter.out.mail.transport.MailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.MimeMailComposer
import kr.co.mate.mate_api.adapter.out.mail.transport.PreparedMail
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.CompanyMembershipInvitationMailProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.transaction.event.TransactionalEventListenerFactory
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionSynchronizationUtils
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Properties

class CompanyMembershipApprovalMailRequestedListenerTest {
    private val event = CompanyMembershipApprovalMailRequestedEvent(17L, Email.of("applicant@example.invalid"), "메이트건설")
    private val submitted = mutableListOf<PreparedMail>()
    private var result = MailSubmissionResult(MailSubmissionOutcome.ACCEPTED)
    private val adapter =
        CompanyMembershipApprovalMailAdapter(
            MailTransport {
                submitted.add(it)
                result
            },
            MimeMailComposer(Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC)),
            CompanyMembershipInvitationMailProperties("sender@example.invalid"),
        )

    @Test
    @DisplayName("커밋 후에만 인증 주소 한 곳으로 소속 승인 안내를 한 번 제출한다")
    fun on_committed_submitsOneApprovalMail() {
        publishAndComplete(TransactionSynchronization.STATUS_COMMITTED)

        val prepared = submitted.single()
        val message = MimeMessage(Session.getInstance(Properties()), prepared.copyMimeBytes().inputStream())
        assertThat(prepared.from).isEqualTo("sender@example.invalid")
        assertThat(prepared.recipient).isEqualTo(event.recipient.value)
        assertThat(message.allRecipients.map { it.toString() }).containsExactly(event.recipient.value)
        assertThat(message.subject).contains("소속 신청이 승인")
        assertThat(message.content.toString()).contains(event.companyName, "소속 신청을 승인")
    }

    @Test
    @DisplayName("이벤트 발행 뒤 승인 트랜잭션이 롤백되면 발송하지 않는다")
    fun on_rolledBack_doesNotSubmit() {
        publishAndComplete(TransactionSynchronization.STATUS_ROLLED_BACK)

        assertThat(submitted).isEmpty()
    }

    @Test
    @ExtendWith(OutputCaptureExtension::class)
    @DisplayName("메일 서버 접수 여부가 불확실해도 예외 전파나 재시도 없이 신청 번호만 기록한다")
    fun on_unknownSubmission_doesNotRetryOrExposeRecipient(output: CapturedOutput) {
        result = MailSubmissionResult(MailSubmissionOutcome.UNKNOWN, MailSubmissionReason.SES_RESULT_UNKNOWN)

        CompanyMembershipApprovalMailRequestedListener(adapter).on(event)

        assertThat(submitted).hasSize(1)
        assertThat(event.toString()).doesNotContain(event.recipient.value, event.companyName)
        assertThat(output.all)
            .contains("COMPANY_MEMBERSHIP_APPROVAL_MAIL_FAILED", "requestId=17")
            .doesNotContain(event.recipient.value, event.companyName)
    }

    // DB 없이 Spring이 등록한 실제 이벤트 리스너에 트랜잭션 완료 상태를 전달한다.
    private fun publishAndComplete(status: Int) {
        AnnotationConfigApplicationContext().use { context ->
            context.beanFactory.registerSingleton("approvalMail", adapter)
            context.register(TransactionalEventListenerFactory::class.java, CompanyMembershipApprovalMailRequestedListener::class.java)
            context.refresh()
            TransactionSynchronizationManager.initSynchronization()
            try {
                TransactionSynchronizationManager.setActualTransactionActive(true)
                context.publishEvent(event)
                assertThat(submitted).isEmpty()
                TransactionSynchronizationUtils.triggerAfterCompletion(status)
            } finally {
                TransactionSynchronizationManager.clear()
            }
        }
    }
}
