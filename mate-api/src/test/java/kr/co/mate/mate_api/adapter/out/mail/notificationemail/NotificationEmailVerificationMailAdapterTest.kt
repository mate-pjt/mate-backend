package kr.co.mate.mate_api.adapter.out.mail.notificationemail

import jakarta.mail.Session
import jakarta.mail.internet.MimeMessage
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionOutcome
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionResult
import kr.co.mate.mate_api.adapter.out.mail.transport.MailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.MimeMailComposer
import kr.co.mate.mate_api.adapter.out.mail.transport.PreparedMail
import kr.co.mate.mate_api.application.port.out.notificationemail.SendNotificationEmailVerificationMailCommand
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.NotificationEmailProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.Properties

class NotificationEmailVerificationMailAdapterTest {
    private val submitted = mutableListOf<PreparedMail>()
    private val transport =
        MailTransport { message ->
            submitted.add(message)
            MailSubmissionResult(MailSubmissionOutcome.ACCEPTED)
        }
    private val clock = Clock.fixed(Instant.parse("2026-09-06T00:00:00Z"), ZoneOffset.UTC)
    private val composer = MimeMailComposer(clock)
    private val properties = NotificationEmailProperties("no-reply@mate.test", KEY)
    private val adapter = NotificationEmailVerificationMailAdapter(transport, composer, properties)

    @Test
    fun `네 자리 코드와 3분 수명을 지정한 대상에게만 발송한다`() {
        val command = SendNotificationEmailVerificationMailCommand(Email.of("alternate@example.com"), "0172")

        adapter.send(command)

        val prepared = submitted.single()
        val message = MimeMessage(Session.getInstance(Properties()), prepared.copyMimeBytes().inputStream())
        assertThat(prepared.from).isEqualTo("no-reply@mate.test")
        assertThat(prepared.recipient).isEqualTo("alternate@example.com")
        assertThat(message.from.map { it.toString() }).containsExactly(prepared.from)
        assertThat(message.allRecipients.map { it.toString() }).containsExactly(prepared.recipient)
        assertThat(message.subject).isEqualTo("[Mate] 알림 수신 이메일 인증번호")
        assertThat(message.content).isEqualTo("인증번호는 0172입니다. 3분 안에 입력해 주세요.")
        assertThat(message.sentDate.toInstant()).isEqualTo(clock.instant())
        assertThat(message.contentType).containsIgnoringCase("charset=UTF-8")
        assertThat(prepared.toString()).doesNotContain("alternate@example.com", "0172")
        assertThat(command.toString()).doesNotContain("alternate@example.com", "0172")
    }

    private companion object {
        val KEY: String = Base64.getEncoder().encodeToString(ByteArray(32) { 7 })
    }
}
