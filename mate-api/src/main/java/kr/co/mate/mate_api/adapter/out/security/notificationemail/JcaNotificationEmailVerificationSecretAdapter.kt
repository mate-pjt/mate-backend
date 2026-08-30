package kr.co.mate.mate_api.adapter.out.security.notificationemail

import kr.co.mate.mate_api.application.port.out.notificationemail.GeneratedNotificationEmailVerificationCode
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailVerificationSecretPort
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.NotificationEmailProperties
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** 네 자리 인증번호를 생성하고 DB에 저장할 수 있는 domain-separated HMAC 검증값으로 바꾼다. */
@Component
class JcaNotificationEmailVerificationSecretAdapter(
    properties: NotificationEmailProperties,
    private val secureRandom: SecureRandom,
) : NotificationEmailVerificationSecretPort {
    private val verificationKey = properties.verificationKey()
    private val urlEncoder = Base64.getUrlEncoder().withoutPadding()

    /** 0을 포함한 안전한 난수 범위에서 항상 네 자리 인증번호와 HMAC 검증값을 만든다. */
    override fun generate(
        verificationId: UUID,
        email: Email,
    ): GeneratedNotificationEmailVerificationCode {
        val code = secureRandom.nextInt(CODE_BOUND).toString().padStart(CODE_LENGTH, '0')
        return GeneratedNotificationEmailVerificationCode(code, digest(verificationId, email, code))
    }

    /** 제출 코드 형식을 먼저 제한하고 HMAC byte 배열을 timing-safe 방식으로 비교한다. */
    override fun matches(
        verificationId: UUID,
        email: Email,
        submittedCode: String,
        expectedDigest: String,
    ): Boolean {
        if (submittedCode.length != CODE_LENGTH || submittedCode.any { it !in '0'..'9' }) return false
        val actual = decodeUrl(digest(verificationId, email, submittedCode)) ?: return false
        val expected = decodeUrl(expectedDigest) ?: return false
        return MessageDigest.isEqual(actual, expected)
    }

    /** challenge ID와 정규화 이메일을 포함해 다른 인증 요청의 digest를 재사용하지 못하게 한다. */
    private fun digest(
        verificationId: UUID,
        email: Email,
        code: String,
    ): String {
        val input = "$VERIFICATION_MARKER\u0000$verificationId\u0000${email.value}\u0000$code"
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(verificationKey, HMAC_ALGORITHM))
        return urlEncoder.encodeToString(mac.doFinal(input.toByteArray(StandardCharsets.UTF_8)))
    }

    /** URL-safe SHA-256 HMAC 형식이 아닌 저장값은 예외 없이 거부한다. */
    private fun decodeUrl(value: String): ByteArray? =
        runCatching { Base64.getUrlDecoder().decode(value) }.getOrNull()?.takeIf { it.size == HMAC_BYTES }

    private companion object {
        const val VERIFICATION_MARKER = "mate:notification-email:verification-code:v1"
        const val HMAC_ALGORITHM = "HmacSHA256"
        const val CODE_BOUND = 10_000
        const val CODE_LENGTH = 4
        const val HMAC_BYTES = 32
    }
}
