package kr.co.mate.mate_api.adapter.out.security.auth

import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedSignupToken
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedVerificationCode
import kr.co.mate.mate_api.application.port.out.auth.result.ParsedRefreshToken
import kr.co.mate.mate_api.domain.auth.enums.AuthRateLimitScope
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Java 표준 암호 기능으로 인증번호 검증값과 추측하기 어려운 가입·refresh token을 생성한다. */
@Component
class JcaAuthenticationSecretAdapter(
    properties: AuthenticationProperties,
    private val secureRandom: SecureRandom,
) : AuthenticationSecretPort {
    private val verificationKey = properties.verificationKey()
    private val rateLimitKey = properties.rateLimitKey()

    /** 안전한 난수로 네 자리 인증번호를 만들고 인증 요청 ID·이메일과 결합한 HMAC 검증값을 만든다. */
    override fun generateVerificationCode(
        verificationId: UUID,
        email: Email,
    ): GeneratedVerificationCode {
        val code = secureRandom.nextInt(10_000).toString().padStart(4, '0')
        return GeneratedVerificationCode(code, verificationDigest(verificationId, email, code))
    }

    /** 잘못 인코딩된 검증값은 거부하고 계산된 값과 저장값을 처리 시간이 일정한 방식으로 비교한다. */
    override fun matchesVerificationCode(
        verificationId: UUID,
        email: Email,
        code: String,
        expectedDigest: String,
    ): Boolean {
        val actual = decodeUrl(verificationDigest(verificationId, email, code)) ?: return false
        val expected = decodeUrl(expectedDigest) ?: return false
        return MessageDigest.isEqual(actual, expected)
    }

    /** 인증번호 검증과 다른 전용 키·용도 구분 문자열을 사용해 이메일이나 IP를 익명화한다. */
    override fun digestRateLimitSubject(
        scope: AuthRateLimitScope,
        normalizedSubject: String,
    ): String = hmac(rateLimitKey, "$RATE_MARKER\u0000${scope.name}\u0000$normalizedSubject")

    /** 32바이트 난수를 URL에 안전한 가입 토큰으로 만들고 DB에는 원문 대신 저장할 검증값을 반환한다. */
    override fun generateSignupToken(): GeneratedSignupToken {
        val bytes = ByteArray(SECRET_BYTES).also(secureRandom::nextBytes)
        val value = URL_ENCODER.encodeToString(bytes)
        return GeneratedSignupToken(value, sha256(value))
    }

    /** URL-safe padding 없는 256비트 가입 토큰만 DB 조회용 SHA-256 검증값으로 변환한다. */
    override fun digestSignupToken(signupToken: String): String {
        if (!isEncodedSecret(signupToken)) {
            throw MateException(AuthenticationErrorCode.SIGNUP_GRANT_INVALID)
        }
        return sha256(signupToken)
    }

    /** session ID와 새 256비트 secret을 cookie 원문으로 묶고 용도 구분된 SHA-256 검증값만 DB에 저장하게 한다. */
    override fun generateRefreshToken(sessionId: UUID): GeneratedRefreshToken {
        val secret = URL_ENCODER.encodeToString(ByteArray(SECRET_BYTES).also(secureRandom::nextBytes))
        val value = "$sessionId.$secret"
        val digest = refreshDigest(sessionId, secret)
        return GeneratedRefreshToken(sessionId, value, digest)
    }

    /** UUID와 43자 URL-safe secret이 정확히 하나의 점으로 결합된 cookie만 digest 조회 대상으로 허용한다. */
    override fun parseRefreshToken(value: String): ParsedRefreshToken? {
        val separator = value.indexOf('.')
        if (separator <= 0 || separator != value.lastIndexOf('.')) {
            return null
        }
        val sessionIdText = value.substring(0, separator)
        val secret = value.substring(separator + 1)
        val sessionId = runCatching { UUID.fromString(sessionIdText) }.getOrNull() ?: return null
        if (sessionId.toString() != sessionIdText || !isEncodedSecret(secret)) {
            return null
        }
        return ParsedRefreshToken(sessionId, refreshDigest(sessionId, secret))
    }

    /** Base64 URL digest를 byte 배열로 해석한 뒤 timing-safe 비교를 수행한다. */
    override fun matchesRefreshTokenDigest(
        submittedDigest: String,
        expectedDigest: String,
    ): Boolean {
        val submitted = decodeUrl(submittedDigest) ?: return false
        val expected = decodeUrl(expectedDigest) ?: return false
        return MessageDigest.isEqual(submitted, expected)
    }

    /** 같은 인증번호라도 인증 요청 ID나 이메일이 다르면 검증값이 달라지도록 HMAC 입력을 구성한다. */
    private fun verificationDigest(
        verificationId: UUID,
        email: Email,
        code: String,
    ): String = hmac(verificationKey, "$VERIFICATION_MARKER\u0000$verificationId\u0000${email.value}\u0000$code")

    /** refresh token 생성과 제출 검증이 같은 domain-separated SHA-256 입력을 사용하게 한다. */
    private fun refreshDigest(
        sessionId: UUID,
        secret: String,
    ): String = sha256("$REFRESH_MARKER\u0000$sessionId\u0000$secret")

    /** 지정한 비밀 키로 HmacSHA256을 계산해 URL에 안전한 문자열로 반환한다. */
    private fun hmac(
        key: ByteArray,
        value: String,
    ): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return URL_ENCODER.encodeToString(mac.doFinal(value.toByteArray(StandardCharsets.UTF_8)))
    }

    /** 비교할 검증값을 URL-safe Base64로 해석하며 형식이 잘못된 값은 예외 없이 거부한다. */
    private fun decodeUrl(value: String): ByteArray? = runCatching { Base64.getUrlDecoder().decode(value) }.getOrNull()

    /** URL-safe padding 없는 43자 문자열이 실제 32바이트 secret인지 확인한다. */
    private fun isEncodedSecret(value: String): Boolean =
        value.length == ENCODED_SECRET_LENGTH &&
            value.all { it.isAsciiLetterOrDigit() || it == '_' || it == '-' } &&
            decodeUrl(value)?.size == SECRET_BYTES

    /** SHA-256 결과를 URL-safe padding 없는 Base64 문자열로 반환한다. */
    private fun sha256(value: String): String =
        URL_ENCODER.encodeToString(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8)))

    /** Locale이나 Unicode 분류에 기대지 않고 토큰에 허용된 ASCII 영문·숫자만 판정한다. */
    private fun Char.isAsciiLetterOrDigit(): Boolean = this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9'

    private companion object {
        const val VERIFICATION_MARKER = "mate:auth:verification-code:v1"
        const val RATE_MARKER = "mate:auth:rate-limit:v1"
        const val REFRESH_MARKER = "mate:auth:refresh-token:v1"
        const val SECRET_BYTES = 32
        const val ENCODED_SECRET_LENGTH = 43
        val URL_ENCODER: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
    }
}
