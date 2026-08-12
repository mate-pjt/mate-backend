package kr.co.mate.mate_api.adapter.out.mail.auth

import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.config.properties.RateLimitProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.eq
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.thymeleaf.context.IContext
import org.thymeleaf.spring6.SpringTemplateEngine
import org.thymeleaf.templatemode.TemplateMode
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver
import java.awt.image.BufferedImage
import java.security.MessageDigest
import java.time.Duration
import javax.imageio.ImageIO

class SignupVerificationMailTemplateRendererTest {
    @ParameterizedTest
    @ValueSource(strings = ["0000", "0123", "9999"])
    fun `four digit codes preserve every digit in HTML and plain text`(code: String) {
        val rendered = renderer(Duration.ofMinutes(3)).render(code)

        assertThat(rendered.subject).isEqualTo("[메이트] 회원가입 이메일 인증")
        assertThat(rendered.plainText).contains(code, "*인증번호는 3분간 유효합니다.")
        assertThat(rendered.htmlText)
            .contains("메이트 회원가입 인증번호를 안내드립니다.")
            .contains("추천하고 알림까지")
            .contains("cid:mateLogo", "cid:signupVerificationBanner")
            .containsSubsequence(code.map(Char::toString))
    }

    @Test
    fun `renderer passes only four digits and validity minutes to Thymeleaf context`() {
        val templateEngine = mock(SpringTemplateEngine::class.java)
        val contextCaptor = ArgumentCaptor.forClass(IContext::class.java)
        `when`(templateEngine.process(eq("signup-verification"), contextCaptor.capture())).thenReturn("<html></html>")
        val renderer = SignupVerificationMailTemplateRenderer(templateEngine, properties(Duration.ofMinutes(3)))

        renderer.render("0123")

        val variables = contextCaptor.value.variableNames.associateWith { contextCaptor.value.getVariable(it) }
        assertThat(variables)
            .containsOnlyKeys("digit1", "digit2", "digit3", "digit4", "verificationValidityMinutes")
        assertThat(variables)
            .containsEntry("digit1", "0")
            .containsEntry("digit2", "1")
            .containsEntry("digit3", "2")
            .containsEntry("digit4", "3")
            .containsEntry("verificationValidityMinutes", 3L)
    }

    @Test
    fun `rendered HTML keeps the approved safe email layout`() {
        val rendered = renderer(Duration.ofMinutes(7)).render("0123")
        val template = resourceText("/mail-templates/signup-verification.html")

        assertThat(rendered.htmlText)
            .contains("width=\"705\"", "width=\"572\"", "width=\"704\"", "height=\"90\"")
            .contains("width=\"46\"", "height=\"56\"", "*인증번호는 <span>7</span>분간 유효합니다.")
            .doesNotContain("http://", "https://", "${'$'}{", "th:text", "th:utext")
        assertThat(template.lowercase())
            .doesNotContain("th:utext", "<script", "<form", "display: flex", "display:flex", "display: grid", "display:grid")
    }

    @Test
    fun `invalid code is rejected before template rendering`() {
        listOf("123", "12345", "12a3", "１２３４").forEach { invalidCode ->
            assertThatThrownBy { renderer(Duration.ofMinutes(3)).render(invalidCode) }
                .isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Test
    fun `rendered content object redacts code and body from toString`() {
        val rendered = renderer(Duration.ofMinutes(3)).render("0123")

        assertThat(rendered.toString()).isEqualTo("SignupVerificationMailContent(content=[REDACTED])")
        assertThat(rendered.toString()).doesNotContain("0123", "인증번호")
    }

    @Test
    fun `mail PNG resources have approved dimensions transparency and banner bytes`() {
        val logo = image("/mail-assets/mate-logo.png")
        val bannerBytes = resourceBytes("/mail-assets/signup-verification-banner@2x.png")
        val banner = ImageIO.read(bannerBytes.inputStream())

        assertThat(logo.width to logo.height).isEqualTo(42 to 32)
        assertThat(logo.colorModel.hasAlpha()).isTrue()
        assertThat(pixels(logo).any { it and 0x00ffffff == 0x003182f6 }).isTrue()
        assertThat(pixels(logo).any { it ushr 24 == 0 }).isTrue()
        assertThat(banner.width to banner.height).isEqualTo(1408 to 180)
        assertThat(banner.colorModel.hasAlpha()).isTrue()
        assertThat(sha256(bannerBytes)).isEqualTo("ec2402ed5a1674cb318aaf33f87497c09ba5f2a4cf4b5fd992731d096230225f")
    }

    /** 실제 classpath 템플릿을 처리하는 테스트용 전용 엔진을 만든다. */
    private fun renderer(validity: Duration): SignupVerificationMailTemplateRenderer {
        val resolver =
            ClassLoaderTemplateResolver().apply {
                prefix = "mail-templates/"
                suffix = ".html"
                templateMode = TemplateMode.HTML
                characterEncoding = "UTF-8"
            }
        val engine = SpringTemplateEngine().apply { setTemplateResolver(resolver) }
        return SignupVerificationMailTemplateRenderer(engine, properties(validity))
    }

    /** 승인된 인증 설정 중 메일 렌더링에 필요한 유효시간만 바꿔 만든다. */
    private fun properties(validity: Duration) =
        AuthenticationProperties(
            validity,
            Duration.ofMinutes(10),
            Duration.ofSeconds(60),
            KEY_A,
            KEY_B,
            "no-reply@mate.local",
            RateLimitProperties(5, 10, 30, 100, 50, Duration.ofMinutes(10), 5, 50, Duration.ofMinutes(15)),
        )

    /** classpath UTF-8 텍스트 resource를 누락 여부까지 확인해 읽는다. */
    private fun resourceText(path: String): String = resourceBytes(path).toString(Charsets.UTF_8)

    /** classpath resource를 누락 여부까지 확인해 byte 배열로 읽는다. */
    private fun resourceBytes(path: String): ByteArray =
        requireNotNull(javaClass.getResourceAsStream(path)) { "$path resource가 없습니다." }.use { it.readAllBytes() }

    /** PNG resource를 실제 image로 해석해 메일 클라이언트가 읽을 수 있는지 확인한다. */
    private fun image(path: String): BufferedImage = ImageIO.read(resourceBytes(path).inputStream())

    /** 로고가 빈 투명 canvas가 아닌지 색상과 투명 pixel을 확인할 ARGB sequence를 만든다. */
    private fun pixels(image: BufferedImage): Sequence<Int> =
        sequence {
            for (y in 0 until image.height) {
                for (x in 0 until image.width) {
                    yield(image.getRGB(x, y))
                }
            }
        }

    /** 승인된 Figma banner가 변형되지 않았는지 비교할 고정 digest를 계산한다. */
    private fun sha256(value: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(value).joinToString("") { "%02x".format(it) }

    private companion object {
        const val KEY_A = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        const val KEY_B = "ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8="
    }
}
