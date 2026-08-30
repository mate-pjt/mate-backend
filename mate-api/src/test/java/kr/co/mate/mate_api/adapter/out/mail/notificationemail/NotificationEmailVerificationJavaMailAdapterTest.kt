package kr.co.mate.mate_api.adapter.out.mail.notificationemail

import kr.co.mate.mate_api.application.port.out.notificationemail.SendNotificationEmailVerificationMailCommand
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.NotificationEmailProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.springframework.mail.SimpleMailMessage
import org.springframework.mail.javamail.JavaMailSender
import java.util.Base64

class NotificationEmailVerificationJavaMailAdapterTest {
    private val mailSender = mock(JavaMailSender::class.java)
    private val properties = NotificationEmailProperties("no-reply@mate.test", KEY)
    private val adapter = NotificationEmailVerificationJavaMailAdapter(mailSender, properties)

    @Test
    fun `네 자리 코드와 3분 수명을 지정한 대상에게만 발송한다`() {
        val command = SendNotificationEmailVerificationMailCommand(Email.of("alternate@example.com"), "0172")

        adapter.send(command)

        val captor = ArgumentCaptor.forClass(SimpleMailMessage::class.java)
        verify(mailSender).send(captor.capture())
        assertThat(captor.value.from).isEqualTo("no-reply@mate.test")
        assertThat(captor.value.to).containsExactly("alternate@example.com")
        assertThat(captor.value.text).contains("0172", "3분")
        assertThat(command.toString()).doesNotContain("alternate@example.com", "0172")
    }

    private companion object {
        val KEY: String = Base64.getEncoder().encodeToString(ByteArray(32) { 7 })
    }
}
