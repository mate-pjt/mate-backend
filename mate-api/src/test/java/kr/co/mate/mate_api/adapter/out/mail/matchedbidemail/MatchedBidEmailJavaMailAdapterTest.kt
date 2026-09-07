package kr.co.mate.mate_api.adapter.out.mail.matchedbidemail

import jakarta.mail.Address
import jakarta.mail.MessagingException
import jakarta.mail.Multipart
import jakarta.mail.SendFailedException
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailReason
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailResult
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailClassification
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailOrigin
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailSendOutcome
import org.assertj.core.api.Assertions.assertThat
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException
import org.eclipse.angus.mail.smtp.SMTPSendFailedException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.mail.MailSendException
import org.springframework.mail.javamail.JavaMailSenderImpl
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class MatchedBidEmailJavaMailAdapterTest {
    private val renderer = MatchedBidEmailRenderer()
    private val classifier = MatchedBidEmailSmtpOutcomeClassifier()
    private val recipient = Email.of("receiver@example.com")
    private val address = InternetAddress(recipient.value)
    private val clock = Clock.fixed(Instant.parse("2026-09-06T00:00:00Z"), ZoneOffset.UTC)

    @Test
    fun `원점은 인증정보 경로 쿼리 fragment를 거부한다`() {
        listOf(
            "/relative",
            "ftp://example.com",
            "https://user@example.com",
            "https://example.com/",
            "https://example.com/path",
            "https://example.com?q=1",
            "https://example.com#f",
            "https://example.com:99999",
            "https:example.com",
        ).forEach { assertThrows<IllegalArgumentException> { MatchedBidEmailOrigin(it) } }
        assertThat(MatchedBidEmailOrigin("http://localhost:18179").value).isEqualTo("http://localhost:18179")
    }

    @Test
    fun `외부 문자는 escape하고 null 분류 링크 없이 카드수와 확인된 분류수를 구분한다`() {
        val body = renderer.render(payload())
        assertThat(body.html).contains("공고 1건", "추천 분류 1개", "&lt;script&gt;", "&quot;", "&amp;")
        assertThat(body.html).doesNotContain("<script>", "bidClsfcNo=null")
        assertThat(Regex("<a ").findAll(body.html).count()).isEqualTo(2)
        assertThat(body.html).contains("href=\"https://example.com/bids/1\"")
        assertThat(body.text).contains("/bids/1?bidClsfcNo=%EC%A0%9C+1%2F%26%3F")
    }

    @Test
    fun `실제 multipart MIME byte를 측정하고 한도 초과면 외부 제출이 없다`() {
        val sender = CapturingSender()
        val adapter = MatchedBidEmailJavaMailAdapter(sender, renderer, classifier, clock)
        assertThat(adapter.send(payload(), 5L * 1024 * 1024)).isEqualTo(MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.ACCEPTED))
        val sent = sender.messages.single()
        val before = bytes(sent)
        sent.saveChanges()
        assertThat(bytes(sent)).isEqualTo(before)
        val reparsed = MimeMessage(sent.session, before.inputStream())
        val content = (reparsed.content as Multipart).getBodyPart(0).content as Multipart
        assertThat(content.count).isEqualTo(2)
        assertThat(content.getBodyPart(0).content.toString()).contains("저장")
        assertThat(content.getBodyPart(1).content.toString()).contains("&lt;script&gt;")
        assertThat(adapter.send(payload(), 1)).isEqualTo(
            MatchedBidEmailMailResult(
                MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED,
                MatchedBidEmailMailReason.MIME_TOO_LARGE,
            ),
        )
        assertThat(sender.messages).hasSize(1)
    }

    @Test
    fun `SMTP 명령과 응답의 확실한 미접수만 재시도 가능하며 모호한 오류는 Unknown이다`() {
        listOf("MAIL FROM:<sender@example.com>", "RCPT TO:<receiver@example.com>", "DATA", ".").forEach { command ->
            assertThat(classifier.classify(smtp(command, 451), recipient)).isEqualTo(MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED)
            assertThat(classifier.classify(smtp(command, 550), recipient)).isEqualTo(MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED)
        }
        assertThat(classifier.classify(smtp(".", -1), recipient)).isEqualTo(MatchedBidEmailSendOutcome.UNKNOWN)
        assertThat(
            classifier.classify(MailSendException("generic", java.net.SocketTimeoutException()), recipient),
        ).isEqualTo(MatchedBidEmailSendOutcome.UNKNOWN)
        assertThat(classifier.classify(MessagingException("generic"), recipient)).isEqualTo(MatchedBidEmailSendOutcome.UNKNOWN)
        assertThat(classifier.classify(smtp("BDAT", 451), recipient)).isEqualTo(MatchedBidEmailSendOutcome.UNKNOWN)
    }

    @Test
    fun `성공 수신자 배열은 DATA 종료 250 및 해당 주소와 함께 있어야 Accepted다`() {
        assertThat(classifier.classify(smtp(".", 250, arrayOf(address)), recipient)).isEqualTo(MatchedBidEmailSendOutcome.ACCEPTED)
        assertThat(classifier.classify(smtp("DATA", 354, arrayOf(address)), recipient)).isEqualTo(MatchedBidEmailSendOutcome.UNKNOWN)
        assertThat(
            classifier.classify(smtp(".", 250, arrayOf(InternetAddress("other@example.com"))), recipient),
        ).isEqualTo(MatchedBidEmailSendOutcome.UNKNOWN)
        assertThat(classifier.classify(smtp(".", 451, arrayOf(address)), recipient)).isEqualTo(MatchedBidEmailSendOutcome.UNKNOWN)
    }

    @Test
    fun `RCPT 실패는 주소별 코드와 미전송 배열을 함께 확인한다`() {
        val nested = SMTPAddressFailedException(address, "RCPT TO:<receiver@example.com>", 450, "safe fixture")
        val error = SendFailedException("safe fixture", nested, null, arrayOf(address), null)
        assertThat(classifier.classify(MailSendException(mapOf<Any, Exception>("fixture" to error)), recipient))
            .isEqualTo(MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED)
        assertThat(classifier.classify(nested, recipient)).isEqualTo(MatchedBidEmailSendOutcome.UNKNOWN)
    }

    @Test
    fun `공사 전체 링크와 한국어 KST 자리구분 표시는 저장값을 바꾸지 않는다`() {
        val original = payload()
        val card =
            original.cards.single().copy(
                bidType = BidType.CONSTRUCTION,
                bidEndAt = Instant.parse("2026-09-06T01:30:00Z"),
                estimatedPrice = 123456789,
                classifications = listOf(MatchedBidEmailClassification(null, 1234567)),
            )
        val body = renderer.render(MatchedBidEmailPayload(original.recipient, original.from, original.origin, listOf(card)))
        assertThat(body.html).contains("공고 전체", "공고 종류: 공사", "2026-09-06 10:30 KST", "123,456,789원", "1,234,567원")
        assertThat(body.html).contains("href=\"https://example.com/bids/1\"").doesNotContain("bidClsfcNo=", "분류: 미확인", "CONSTRUCTION")
        assertThat(card.bidEndAt).isEqualTo(Instant.parse("2026-09-06T01:30:00Z"))
        assertThat(card.estimatedPrice).isEqualTo(123456789)
    }

    @Test
    fun `실제 5MiB보다 큰 인코딩 MIME은 크기 사유를 남기고 부분 제출하지 않는다`() {
        val original = payload()
        val large =
            MatchedBidEmailPayload(
                original.recipient,
                original.from,
                original.origin,
                listOf(original.cards.single().copy(noticeName = "한".repeat(1024 * 1024))),
            )
        val sender = CapturingSender()
        val adapter = MatchedBidEmailJavaMailAdapter(sender, renderer, classifier, clock)
        assertThat(adapter.send(large, 5L * 1024 * 1024)).isEqualTo(
            MatchedBidEmailMailResult(
                MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED,
                MatchedBidEmailMailReason.MIME_TOO_LARGE,
            ),
        )
        assertThat(sender.messages).isEmpty()
    }

    @Test
    fun `안전한 원인은 접수 결과와 모순된 조합을 허용하지 않는다`() {
        assertThrows<IllegalArgumentException> {
            MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.ACCEPTED, MatchedBidEmailMailReason.MIME_TOO_LARGE)
        }
        assertThrows<IllegalArgumentException> {
            MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED, MatchedBidEmailMailReason.MIME_RENDERING_FAILED)
        }
        assertThrows<IllegalArgumentException> { MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.UNKNOWN, null) }
    }

    private fun smtp(
        command: String,
        code: Int,
        sent: Array<Address>? = null,
    ) = SMTPSendFailedException(command, code, "safe fixture", null, sent, arrayOf(address), null)

    private fun payload() =
        MatchedBidEmailPayload(
            recipient,
            Email.of("sender@example.com"),
            MatchedBidEmailOrigin("https://example.com"),
            listOf(
                MatchedBidEmailCard(
                    1,
                    "저장 <script>\"&'",
                    BidType.GOODS,
                    "기관 <img>",
                    null,
                    null,
                    listOf(MatchedBidEmailClassification("제 1/&?", 100), MatchedBidEmailClassification(null, null)),
                ),
            ),
        )

    private fun bytes(message: MimeMessage): ByteArray = ByteArrayOutputStream().also { message.writeTo(it) }.toByteArray()

    private class CapturingSender : JavaMailSenderImpl() {
        val messages = mutableListOf<MimeMessage>()

        override fun send(vararg mimeMessages: MimeMessage) {
            messages.addAll(mimeMessages)
        }
    }
}
