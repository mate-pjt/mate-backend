package kr.co.mate.mate_api.adapter.out.mail.auth

import jakarta.mail.BodyPart
import jakarta.mail.Session
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedVerificationCode
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.config.properties.RateLimitProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.mail.javamail.JavaMailSender
import org.thymeleaf.spring6.SpringTemplateEngine
import org.thymeleaf.templatemode.TemplateMode
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver
import java.time.Duration
import java.util.Properties

class SpringVerificationMailAdapterTest {
    private val mailSender = mock(JavaMailSender::class.java)
    private lateinit var adapter: SpringVerificationMailAdapter

    @BeforeEach
    fun setUp() {
        `when`(mailSender.createMimeMessage()).thenReturn(MimeMessage(Session.getInstance(Properties())))
        adapter = SpringVerificationMailAdapter(mailSender, properties(), renderer())
    }

    @Test
    fun `send builds exact related alternative and CID MIME structure`() {
        val captor = ArgumentCaptor.forClass(MimeMessage::class.java)

        adapter.sendVerificationCode(EMAIL, CODE)

        verify(mailSender).send(captor.capture())
        val message = captor.value.apply { saveChanges() }
        assertThat(message.from.single().toString()).isEqualTo("no-reply@mate.local")
        assertThat(message.allRecipients.single().toString()).isEqualTo(EMAIL.value)
        assertThat(message.subject).isEqualTo("[메이트] 회원가입 이메일 인증")

        val related = message.content as MimeMultipart
        assertThat(related.contentType).startsWith("multipart/related")
        assertThat(related.count).isEqualTo(3)

        val alternative = related.getBodyPart(0).content as MimeMultipart
        assertThat(alternative.contentType).startsWith("multipart/alternative")
        assertThat(alternative.count).isEqualTo(2)
        assertTextPart(alternative.getBodyPart(0), "text/plain", CODE.value)
        assertTextPart(alternative.getBodyPart(1), "text/html", "cid:mateLogo")

        assertInlinePng(related.getBodyPart(1), "<mateLogo>")
        assertInlinePng(related.getBodyPart(2), "<signupVerificationBanner>")
        assertThat(message.contentType).doesNotContain("multipart/mixed")
        assertThat(messageText(related)).doesNotContain(CODE.digest, EMAIL.value)
    }

    @Test
    fun `mail sender failure propagates without wrapping`() {
        val failure = IllegalStateException("smtp unavailable")
        doThrow(failure).`when`(mailSender).send(any(MimeMessage::class.java))

        assertThatThrownBy { adapter.sendVerificationCode(EMAIL, CODE) }.isSameAs(failure)
    }

    @Test
    fun `template rendering failure propagates before MIME creation`() {
        val failure = IllegalStateException("template unavailable")
        val failedRenderer = mock(SignupVerificationMailTemplateRenderer::class.java)
        doThrow(failure).`when`(failedRenderer).render(CODE.value)
        val failedAdapter = SpringVerificationMailAdapter(mailSender, properties(), failedRenderer)

        assertThatThrownBy { failedAdapter.sendVerificationCode(EMAIL, CODE) }.isSameAs(failure)
        verify(mailSender, never()).createMimeMessage()
    }

    @Test
    fun `MIME creation failure propagates without wrapping`() {
        val failure = IllegalStateException("MIME unavailable")
        `when`(mailSender.createMimeMessage()).thenThrow(failure)

        assertThatThrownBy { adapter.sendVerificationCode(EMAIL, CODE) }.isSameAs(failure)
    }

    /** 본문 part의 media type, UTF-8 문자셋과 승인 내용을 함께 확인한다. */
    private fun assertTextPart(
        part: BodyPart,
        mediaType: String,
        expectedContent: String,
    ) {
        assertThat(part.contentType.lowercase()).startsWith(mediaType).contains("charset=utf-8")
        assertThat(part.content.toString()).contains(expectedContent)
    }

    /** inline image가 PNG content type과 정확한 Content-ID로 구성됐는지 확인한다. */
    private fun assertInlinePng(
        part: BodyPart,
        expectedContentId: String,
    ) {
        assertThat(part.contentType.lowercase()).startsWith("image/png")
        assertThat(part.disposition).isEqualToIgnoringCase("inline")
        assertThat(part.getHeader("Content-ID").single()).isEqualTo(expectedContentId)
    }

    /** MIME 전체 본문을 모아 recipient나 digest가 섞이지 않았는지 검사한다. */
    private fun messageText(multipart: MimeMultipart): String =
        (0 until multipart.count).joinToString("\n") { index ->
            when (val content = multipart.getBodyPart(index).content) {
                is MimeMultipart -> messageText(content)
                is String -> content
                else -> ""
            }
        }

    /** 실제 classpath mail template을 사용하는 전용 renderer를 만든다. */
    private fun renderer(): SignupVerificationMailTemplateRenderer {
        val resolver =
            ClassLoaderTemplateResolver().apply {
                prefix = "mail-templates/"
                suffix = ".html"
                templateMode = TemplateMode.HTML
                characterEncoding = "UTF-8"
            }
        val engine = SpringTemplateEngine().apply { setTemplateResolver(resolver) }
        return SignupVerificationMailTemplateRenderer(engine, properties())
    }

    /** 승인된 로컬 인증 설정을 adapter 테스트에 제공한다. */
    private fun properties() =
        AuthenticationProperties(
            Duration.ofMinutes(3),
            Duration.ofMinutes(10),
            Duration.ofSeconds(60),
            KEY_A,
            KEY_B,
            "no-reply@mate.local",
            RateLimitProperties(5, 10, 30, 100, 50, Duration.ofMinutes(10), 5, 50, Duration.ofMinutes(15)),
        )

    private companion object {
        val EMAIL = Email.of("mail@example.com")
        val CODE = GeneratedVerificationCode("0123", "code-digest")
        const val KEY_A = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        const val KEY_B = "ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8="
    }
}
