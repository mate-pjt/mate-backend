package kr.co.mate.mate_api.adapter.out.mail.auth

import jakarta.mail.internet.MimeMessage
import kr.co.mate.mate_api.application.port.out.auth.VerificationMailPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedVerificationCode
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import org.springframework.core.io.ClassPathResource
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.MimeMessageHelper
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets

/** timeout이 설정된 Spring Mail sender로 인증번호를 동기 발송한다. */
@Component
class SpringVerificationMailAdapter(
    private val mailSender: JavaMailSender,
    private val properties: AuthenticationProperties,
    private val templateRenderer: SignupVerificationMailTemplateRenderer,
) : VerificationMailPort {
    /** 인증번호 원문만 렌더러에 전달하고 plain·HTML·CID 이미지를 하나의 메일로 동기 발송한다. */
    override fun sendVerificationCode(
        email: Email,
        code: GeneratedVerificationCode,
    ) {
        val rendered = templateRenderer.render(code.value)
        val message = mailSender.createMimeMessage()
        configureMessage(message, email, rendered)
        mailSender.send(message)
    }

    /** multipart/related 아래 alternative 본문을 먼저 만들고 두 PNG를 CID inline part로 추가한다. */
    private fun configureMessage(
        message: MimeMessage,
        email: Email,
        rendered: SignupVerificationMailContent,
    ) {
        val helper =
            MimeMessageHelper(
                message,
                MimeMessageHelper.MULTIPART_MODE_RELATED,
                StandardCharsets.UTF_8.name(),
            )
        helper.setFrom(properties.mailFrom)
        helper.setTo(email.value)
        helper.setSubject(rendered.subject)
        helper.setText(rendered.plainText, rendered.htmlText)
        helper.addInline(LOGO_CONTENT_ID, ClassPathResource(LOGO_RESOURCE), IMAGE_PNG)
        helper.addInline(BANNER_CONTENT_ID, ClassPathResource(BANNER_RESOURCE), IMAGE_PNG)
    }

    private companion object {
        const val IMAGE_PNG = "image/png"
        const val LOGO_CONTENT_ID = "mateLogo"
        const val BANNER_CONTENT_ID = "signupVerificationBanner"
        const val LOGO_RESOURCE = "mail-assets/mate-logo.png"
        const val BANNER_RESOURCE = "mail-assets/signup-verification-banner@2x.png"
    }
}
