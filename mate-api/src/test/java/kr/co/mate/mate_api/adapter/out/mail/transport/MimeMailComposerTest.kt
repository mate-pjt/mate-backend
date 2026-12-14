package kr.co.mate.mate_api.adapter.out.mail.transport

import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.core.io.ClassPathResource
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Properties

class MimeMailComposerTest {
    private val composer = MimeMailComposer(Clock.fixed(Instant.parse("2026-09-29T00:00:00Z"), ZoneOffset.UTC))

    @ParameterizedTest
    @ValueSource(
        strings = [
            "",
            " ",
            "invalid",
            "a@example.invalid,b@example.invalid",
            "team:a@example.invalid;",
            "a@example.invalid\r\nBcc: b@example.invalid",
        ],
    )
    @DisplayName("잘못된 발신·수신 주소는 MIME 생성 단계에서 원문과 cause 없이 거절한다")
    fun compose_invalidAddress_rejectsWithoutExposingInput(address: String) {
        listOf(address to "recipient@example.invalid", "sender@example.invalid" to address).forEach { (from, recipient) ->
            val failure =
                assertThrows<IllegalStateException> {
                    composer.compose(from, recipient, "SECRET-SUBJECT", "SECRET-BODY")
                }
            assertThat(failure.message).isEqualTo("Mail composition failed")
            assertThat(failure.cause).isNull()
            assertThat(failure.suppressed).isEmpty()
            assertThat(failure.stackTraceToString()).doesNotContain("SECRET-SUBJECT", "SECRET-BODY", "example.invalid")
        }
    }

    @Test
    @DisplayName("HTML이 없는 메일에 내장 이미지를 지정하면 입력 원문과 원인 예외 없이 거절한다")
    fun compose_inlineImageWithoutHtml_rejectsWithoutExposingInput() {
        val image = InlinePng("SECRET-ID", ClassPathResource("mail/matched-bid-banner.png"))
        val failure =
            assertThrows<IllegalStateException> {
                composer.compose("sender@example.invalid", "recipient@example.invalid", "SECRET-SUBJECT", "SECRET-BODY", inlinePng = image)
            }

        assertThat(failure.message).isEqualTo("Mail composition failed")
        assertThat(failure.cause).isNull()
        assertThat(failure.suppressed).isEmpty()
        assertThat(failure.stackTraceToString()).doesNotContain("SECRET-SUBJECT", "SECRET-BODY", "SECRET-ID", "example.invalid")
    }

    @Test
    @DisplayName("표시 이름이 있는 주소도 envelope와 MIME에서 같은 단일 주소다")
    fun compose_displayNames_preservesSingleEnvelopeAddress() {
        val mail = composer.compose("발신자 <sender@example.invalid>", "수신자 <recipient@example.invalid>", "제목", "본문")
        val mime = MimeMessage(Session.getInstance(Properties()), mail.copyMimeBytes().inputStream())

        assertThat(mail.from).isEqualTo("sender@example.invalid")
        assertThat(mail.recipient).isEqualTo("recipient@example.invalid")
        assertThat(mime.from.map { (it as InternetAddress).address }).containsExactly(mail.from)
        assertThat(mime.allRecipients.map { (it as InternetAddress).address }).containsExactly(mail.recipient)
        assertThat(mime.subject).isEqualTo("제목")
        assertThat(mime.content).isEqualTo("본문")
        assertThat(mail.sizeBytes).isEqualTo(mail.copyMimeBytes().size.toLong())
    }
}
