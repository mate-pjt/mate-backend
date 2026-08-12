package kr.co.mate.mate_api.adapter.out.mail.auth

import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Component
import org.thymeleaf.context.Context
import org.thymeleaf.spring6.SpringTemplateEngine
import java.util.Locale

/** 인증번호 원문과 설정된 유효시간만으로 회원가입 인증 메일 본문을 만든다. */
@Component
class SignupVerificationMailTemplateRenderer(
    @param:Qualifier("authenticationMailTemplateEngine")
    private val templateEngine: SpringTemplateEngine,
    private val properties: AuthenticationProperties,
) {
    /** digest나 수신자 정보를 포함하지 않고 네 자리 인증번호의 HTML·plain 본문을 렌더링한다. */
    fun render(verificationCode: String): SignupVerificationMailContent {
        require(VERIFICATION_CODE_PATTERN.matches(verificationCode)) { "인증번호는 정확히 네 자리 숫자여야 합니다." }

        val validityMinutes = properties.verificationCodeValidity.toMinutes()
        val context =
            Context(Locale.KOREAN).apply {
                setVariable("digit1", verificationCode[0].toString())
                setVariable("digit2", verificationCode[1].toString())
                setVariable("digit3", verificationCode[2].toString())
                setVariable("digit4", verificationCode[3].toString())
                setVariable("verificationValidityMinutes", validityMinutes)
            }

        return SignupVerificationMailContent(
            subject = SUBJECT,
            plainText = plainText(verificationCode, validityMinutes),
            htmlText = templateEngine.process(TEMPLATE_NAME, context),
        )
    }

    /** HTML을 표시하지 못하는 메일 클라이언트에도 동일한 인증번호와 유효시간을 안내한다. */
    private fun plainText(
        verificationCode: String,
        validityMinutes: Long,
    ): String =
        """
        메이트
        입찰의 경험을 바꾸는 새로운 기준, 메이트

        [메이트] 회원가입 이메일 인증

        안녕하세요!
        입찰의 경험을 바꾸는 새로운 기준, 메이트 입니다.

        메이트 서비스 이용을 위한 회원가입 인증번호입니다.
        아래의 인증번호 4자리를 가입 화면에 입력해 주세요.

        $verificationCode
        *인증번호는 ${validityMinutes}분간 유효합니다.

        사업자번호 하나로 나에게 딱 맞는 공고알림을 추천하고 알림까지.
        메이트가 사장님의 입찰에 함께하겠습니다!

        감사합니다.
        메이트 드림.
        """.trimIndent()

    private companion object {
        const val SUBJECT = "[메이트] 회원가입 이메일 인증"
        const val TEMPLATE_NAME = "signup-verification"
        val VERIFICATION_CODE_PATTERN = Regex("^[0-9]{4}$")
    }
}

/** 인증번호가 포함된 렌더링 결과가 기본 객체 출력으로 유출되지 않게 한다. */
class SignupVerificationMailContent(
    val subject: String,
    val plainText: String,
    val htmlText: String,
) {
    /** 로그에 본문이나 인증번호를 남기지 않는다. */
    override fun toString(): String = "SignupVerificationMailContent(content=[REDACTED])"
}
