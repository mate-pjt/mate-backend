package kr.co.mate.mate_api.adapter.out.mail.matchedbidemail

import jakarta.mail.Address
import jakarta.mail.MessagingException
import jakarta.mail.Multipart
import jakarta.mail.SendFailedException
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionOutcome
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionReason
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionResult
import kr.co.mate.mate_api.adapter.out.mail.transport.MailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.MimeMailComposer
import kr.co.mate.mate_api.adapter.out.mail.transport.PreparedMail
import kr.co.mate.mate_api.adapter.out.mail.transport.SmtpMailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.SmtpOutcomeClassifier
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailListing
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
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.core.io.ClassPathResource
import org.springframework.mail.MailSendException
import org.springframework.mail.javamail.JavaMailSenderImpl
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class MatchedBidEmailMailAdapterTest {
    private val renderer = MatchedBidEmailRenderer()
    private val classifier = SmtpOutcomeClassifier()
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
        assertThat(Regex("<a ").findAll(body.html).count()).isEqualTo(4)
        assertThat(body.html)
            .contains("href=\"https://example.com/bids\"", "href=\"https://example.com/bids/1?bidClsfcNo=%EC%A0%9C+1%2F%26%3F\"")
        assertThat(body.html).contains("href=\"https://example.com/bids/1\"")
        assertThat(body.text).contains("/bids/1?bidClsfcNo=%EC%A0%9C+1%2F%26%3F")
    }

    @Test
    @DisplayName("발송일과 공고별 번호·지역을 표와 일반 텍스트에 같은 순서로 표시한다")
    fun render_multipleListings_preservesDateCountsAndOrder() {
        val original = payload()
        val first = original.cards.single()
        val input =
            MatchedBidEmailPayload(
                original.recipient,
                original.from,
                original.origin,
                listOf(first, first.copy(bidNoticeId = 2, noticeName = "두 번째 공고")),
                LocalDate.of(2026, 7, 20),
                mapOf(
                    2L to MatchedBidEmailListing("공고<2>-001", "충남 & 충북"),
                    1L to MatchedBidEmailListing("R25BK01252718-000", "대전광역시"),
                ),
            )

        val body = renderer.render(input)

        assertThat(body.subject).isEqualTo("[메이트] 26년7월20일 나에게 딱 맞는 공고")
        listOf(body.html, body.text).forEach { content ->
            assertThat(content).contains(body.subject, "오늘의 매칭 공고", "총 2개", "맞춤공고 확인하기", "https://example.com/bids")
            assertThat(content).containsSubsequence("R25BK01252718-000", "대전광역시", "두 번째 공고")
        }
        assertThat(body.html).contains("공고&lt;2&gt;-001", "충남 &amp; 충북", "cid:mate-bid-banner")
        assertThat(body.html).doesNotContain("공고<2>", "mailto:", "src=\"https://")
        assertThat(body.text).contains("공고<2>-001", "충남 & 충북")
    }

    @Test
    @DisplayName("제목이 같은 공사도 금액 안내에서 공고번호와 상세 링크로 구별한다")
    fun render_sameTitle_identifiesEachPriceByNumberAndLink() {
        val original = payload()
        val first =
            original.cards.single().copy(
                noticeName = "환경개선공사",
                bidType = BidType.CONSTRUCTION,
                classifications = listOf(MatchedBidEmailClassification(null, 1000.toBigDecimal())),
            )
        val second = first.copy(bidNoticeId = 2, classifications = listOf(MatchedBidEmailClassification(null, 2000.toBigDecimal())))
        val input =
            MatchedBidEmailPayload(
                original.recipient,
                original.from,
                original.origin,
                listOf(first, second),
                original.deliveryDate,
                mapOf(1L to MatchedBidEmailListing("R1-000", "대전"), 2L to MatchedBidEmailListing("R2-000", "대전")),
            )

        val body = renderer.render(input)

        assertThat(body.html.substringAfter("</h2>")).containsSubsequence(
            "href=\"https://example.com/bids/1\"",
            "환경개선공사 (R1-000)",
            "기초금액: 1,000원",
            "href=\"https://example.com/bids/2\"",
            "환경개선공사 (R2-000)",
            "기초금액: 2,000원",
        )
        assertThat(body.text.substringAfter("추천 분류 0개")).containsSubsequence(
            "환경개선공사 (R1-000)",
            "https://example.com/bids/1",
            "기초금액: 1,000원",
            "환경개선공사 (R2-000)",
            "https://example.com/bids/2",
            "기초금액: 2,000원",
        )
    }

    @Test
    fun `실제 multipart MIME byte를 측정하고 한도 초과면 외부 제출이 없다`() {
        val sender = CapturingSender()
        val prepared = mutableListOf<PreparedMail>()
        val smtp = SmtpMailTransport(sender, classifier)
        val transport =
            MailTransport { message ->
                prepared.add(message)
                smtp.submit(message)
            }
        val adapter = MatchedBidEmailMailAdapter(transport, renderer, MimeMailComposer(clock))
        assertThat(adapter.send(payload(), 5L * 1024 * 1024)).isEqualTo(MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.ACCEPTED))
        val sent = sender.messages.single()
        val before = bytes(sent)
        val measured = prepared.single()
        assertThat(before).isEqualTo(measured.copyMimeBytes())
        assertThat(before.size.toLong()).isEqualTo(measured.sizeBytes)
        measured.copyMimeBytes().fill(0)
        assertThat(measured.copyMimeBytes()).isEqualTo(before)
        sent.saveChanges()
        assertThat(bytes(sent)).isEqualTo(before)
        val reparsed = MimeMessage(sent.session, before.inputStream())
        val related = (reparsed.content as Multipart).getBodyPart(0).content as Multipart
        assertThat(related.contentType).startsWith("multipart/related")
        assertThat(related.count).isEqualTo(2)
        val image = related.getBodyPart(1)
        assertThat(image.disposition).isEqualTo("inline")
        assertThat(image.getHeader("Content-ID")).containsExactly("<mate-bid-banner>")
        assertThat(image.contentType).startsWith("image/png")
        assertThat(image.inputStream.use { it.readBytes() }).isEqualTo(ClassPathResource("mail/matched-bid-banner.png").contentAsByteArray)
        val content = related.getBodyPart(0).content as Multipart
        assertThat(content.contentType).startsWith("multipart/alternative")
        assertThat(content.count).isEqualTo(2)
        assertThat(content.getBodyPart(0).content.toString()).contains("저장")
        assertThat(content.getBodyPart(1).content.toString()).contains("&lt;script&gt;", "cid:mate-bid-banner")
        assertThat(adapter.send(payload(), 1)).isEqualTo(
            MatchedBidEmailMailResult(
                MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED,
                MatchedBidEmailMailReason.MIME_TOO_LARGE,
            ),
        )
        assertThat(sender.messages).hasSize(1)
        assertThat(prepared).hasSize(1)
    }

    @Test
    fun `SMTP 명령과 응답의 확실한 미접수만 재시도 가능하며 모호한 오류는 Unknown이다`() {
        listOf("MAIL FROM:<sender@example.com>", "RCPT TO:<receiver@example.com>", "DATA", ".").forEach { command ->
            assertThat(classifier.classify(smtp(command, 451), recipient.value)).isEqualTo(MailSubmissionOutcome.TEMPORARY_NOT_ACCEPTED)
            assertThat(classifier.classify(smtp(command, 550), recipient.value)).isEqualTo(MailSubmissionOutcome.PERMANENT_NOT_ACCEPTED)
        }
        assertThat(classifier.classify(smtp(".", -1), recipient.value)).isEqualTo(MailSubmissionOutcome.UNKNOWN)
        assertThat(
            classifier.classify(MailSendException("generic", java.net.SocketTimeoutException()), recipient.value),
        ).isEqualTo(MailSubmissionOutcome.UNKNOWN)
        assertThat(classifier.classify(MessagingException("generic"), recipient.value)).isEqualTo(MailSubmissionOutcome.UNKNOWN)
        assertThat(classifier.classify(smtp("BDAT", 451), recipient.value)).isEqualTo(MailSubmissionOutcome.UNKNOWN)
    }

    @Test
    fun `성공 수신자 배열은 DATA 종료 250 및 해당 주소와 함께 있어야 Accepted다`() {
        assertThat(classifier.classify(smtp(".", 250, arrayOf(address)), recipient.value)).isEqualTo(MailSubmissionOutcome.ACCEPTED)
        assertThat(classifier.classify(smtp("DATA", 354, arrayOf(address)), recipient.value)).isEqualTo(MailSubmissionOutcome.UNKNOWN)
        assertThat(
            classifier.classify(smtp(".", 250, arrayOf(InternetAddress("other@example.com"))), recipient.value),
        ).isEqualTo(MailSubmissionOutcome.UNKNOWN)
        assertThat(classifier.classify(smtp(".", 451, arrayOf(address)), recipient.value)).isEqualTo(MailSubmissionOutcome.UNKNOWN)
    }

    @Test
    fun `RCPT 실패는 주소별 코드와 미전송 배열을 함께 확인한다`() {
        val nested = SMTPAddressFailedException(address, "RCPT TO:<receiver@example.com>", 450, "safe fixture")
        val error = SendFailedException("safe fixture", nested, null, arrayOf(address), null)
        assertThat(classifier.classify(MailSendException(mapOf<Any, Exception>("fixture" to error)), recipient.value))
            .isEqualTo(MailSubmissionOutcome.TEMPORARY_NOT_ACCEPTED)
        assertThat(classifier.classify(nested, recipient.value)).isEqualTo(MailSubmissionOutcome.UNKNOWN)
    }

    @Test
    fun `공사 전체 링크와 한국어 KST 자리구분 표시는 저장값을 바꾸지 않는다`() {
        val original = payload()
        val card =
            original.cards.single().copy(
                bidType = BidType.CONSTRUCTION,
                bidEndAt = Instant.parse("2026-09-06T01:30:00Z"),
                estimatedPrice = 123456789,
                classifications = listOf(MatchedBidEmailClassification(null, 1234567.toBigDecimal())),
            )
        val input = MatchedBidEmailPayload(original.recipient, original.from, original.origin, listOf(card), original.deliveryDate)
        val body = renderer.render(input)
        assertThat(body.html).containsSubsequence("공사명", "유형", "지역", "마감", "26-09-06 10:30")
        assertThat(body.html).contains("공고 전체", "공고 종류: 공사", "2026-09-06 10:30 KST", "123,456,789원", "1,234,567원")
        assertThat(body.html).contains("href=\"https://example.com/bids/1\"").doesNotContain("bidClsfcNo=", "분류: 미확인", "CONSTRUCTION")
        assertThat(card.bidEndAt).isEqualTo(Instant.parse("2026-09-06T01:30:00Z"))
        assertThat(card.estimatedPrice).isEqualTo(123456789)
    }

    @Test
    fun `단가계약 소수 기초금액은 반올림하지 않고 소수 자리까지 표시한다`() {
        val original = payload()
        val card =
            original.cards.single().copy(
                classifications = listOf(MatchedBidEmailClassification("1", BigDecimal("1578.86"))),
            )
        val input = MatchedBidEmailPayload(original.recipient, original.from, original.origin, listOf(card), original.deliveryDate)

        val body = renderer.render(input)

        assertThat(body.html).contains("기초금액: 1,578.86원").doesNotContain("기초금액: 1,579원")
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
                original.deliveryDate,
            )
        val sender = CapturingSender()
        val adapter = MatchedBidEmailMailAdapter(SmtpMailTransport(sender, classifier), renderer, MimeMailComposer(clock))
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

    @ParameterizedTest
    @EnumSource(value = MailSubmissionReason::class, mode = EnumSource.Mode.MATCH_ALL, names = ["SES_.*"])
    fun send_sesOutcome_preservesPersistableReason(reason: MailSubmissionReason) {
        val adapter =
            MatchedBidEmailMailAdapter(
                MailTransport { MailSubmissionResult(reason.outcome, reason, 400) },
                renderer,
                MimeMailComposer(clock),
            )
        val result = adapter.send(payload(), 5L * 1024 * 1024)
        assertThat(result.reason?.name).isEqualTo(reason.name)
        assertThat(result.outcome.name).isEqualTo(reason.outcome.name)
    }

    @ParameterizedTest
    @ValueSource(longs = [-1, 0, 1])
    @DisplayName("확정 MIME 크기와 같은 한도는 허용하고 1 byte 부족하면 제출하지 않는다")
    fun send_exactMimeBoundary_submitsOnlyWithinLimit(offset: Long) {
        val input = payload()
        val body = renderer.render(input)
        val prepared =
            MimeMailComposer(clock).compose(input.from.value, input.recipient.value, body.subject, body.text, body.html, body.banner)
        // 임의 Message-ID·multipart 경계가 재생성되지 않도록 실제 작성한 MIME 한 개를 고정한다.
        val composer = mock(MimeMailComposer::class.java)
        `when`(composer.compose(input.from.value, input.recipient.value, body.subject, body.text, body.html, body.banner))
            .thenReturn(prepared)
        val submitted = mutableListOf<PreparedMail>()
        val adapter =
            MatchedBidEmailMailAdapter(
                MailTransport {
                    submitted.add(it)
                    MailSubmissionResult(MailSubmissionOutcome.ACCEPTED)
                },
                renderer,
                composer,
            )

        val result = adapter.send(input, prepared.sizeBytes + offset)

        if (offset < 0) {
            assertThat(result).isEqualTo(
                MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED, MatchedBidEmailMailReason.MIME_TOO_LARGE),
            )
            assertThat(submitted).isEmpty()
        } else {
            assertThat(result).isEqualTo(MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.ACCEPTED))
            assertThat(submitted).containsExactly(prepared)
            assertThat(submitted.single().copyMimeBytes()).isEqualTo(prepared.copyMimeBytes())
        }
    }

    @Test
    @DisplayName("MIME 작성 실패는 원문을 숨긴 영구 미접수이며 외부 제출하지 않는다")
    fun send_compositionFailure_returnsSafeFailureWithoutSubmission() {
        val input = payload()
        val body = renderer.render(input)
        val composer = mock(MimeMailComposer::class.java)
        `when`(composer.compose(input.from.value, input.recipient.value, body.subject, body.text, body.html, body.banner))
            .thenThrow(IllegalStateException("SECRET-COMPOSITION"))
        var submissions = 0
        val adapter =
            MatchedBidEmailMailAdapter(
                MailTransport {
                    submissions++
                    MailSubmissionResult(MailSubmissionOutcome.ACCEPTED)
                },
                renderer,
                composer,
            )

        val result = adapter.send(input, 5L * 1024 * 1024)

        assertThat(result).isEqualTo(
            MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED, MatchedBidEmailMailReason.MIME_RENDERING_FAILED),
        )
        assertThat(result.toString()).doesNotContain("SECRET-COMPOSITION")
        assertThat(submissions).isZero()
    }

    @Test
    @DisplayName("활성 transaction에서는 맞춤 공고를 제출하지 않는다")
    fun send_activeTransaction_rejectsWithoutSubmission() {
        var submissions = 0
        val adapter =
            MatchedBidEmailMailAdapter(
                MailTransport {
                    submissions++
                    MailSubmissionResult(MailSubmissionOutcome.ACCEPTED)
                },
                renderer,
                MimeMailComposer(clock),
            )
        val previous = TransactionSynchronizationManager.isActualTransactionActive()
        try {
            TransactionSynchronizationManager.setActualTransactionActive(true)
            assertThrows<IllegalStateException> { adapter.send(payload(), 5L * 1024 * 1024) }
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(previous)
        }
        assertThat(submissions).isZero()
    }

    @ParameterizedTest
    @ValueSource(longs = [0, -1, Long.MIN_VALUE])
    @DisplayName("0 이하 크기 한도에서는 외부 제출하지 않는다")
    fun send_invalidLimit_rejectsWithoutSubmission(limit: Long) {
        var submissions = 0
        val adapter =
            MatchedBidEmailMailAdapter(
                MailTransport {
                    submissions++
                    MailSubmissionResult(MailSubmissionOutcome.ACCEPTED)
                },
                renderer,
                MimeMailComposer(clock),
            )

        assertThrows<IllegalArgumentException> { adapter.send(payload(), limit) }

        assertThat(submissions).isZero()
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
                    listOf(MatchedBidEmailClassification("제 1/&?", 100.toBigDecimal()), MatchedBidEmailClassification(null, null)),
                ),
            ),
            LocalDate.of(2026, 9, 6),
        )

    private fun bytes(message: MimeMessage): ByteArray = ByteArrayOutputStream().also { message.writeTo(it) }.toByteArray()

    private class CapturingSender : JavaMailSenderImpl() {
        val messages = mutableListOf<MimeMessage>()

        override fun send(vararg mimeMessages: MimeMessage) {
            messages.addAll(mimeMessages)
        }
    }
}
