package kr.co.mate.mate_api.adapter.out.security.auth

import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedSignupToken
import kr.co.mate.mate_api.application.port.out.auth.result.ParsedRefreshToken
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/** Java 표준 암호 기능으로 추측하기 어려운 소셜 가입·refresh token을 생성한다. */
@Component
class JcaAuthenticationSecretAdapter(
    private val secureRandom: SecureRandom,
) : AuthenticationSecretPort {
    /** 소셜 가입 전용 marker를 포함해 기존 email 가입 token과 digest 공간을 분리한다. */
    override fun generateSocialSignupToken(): GeneratedSignupToken {
        val value = URL_ENCODER.encodeToString(ByteArray(SECRET_BYTES).also(secureRandom::nextBytes))
        return GeneratedSignupToken(value, sha256("$SOCIAL_SIGNUP_MARKER\u0000$value"))
    }

    /** URL-safe 256비트 cookie만 소셜 가입 거래 조회용 digest로 바꾼다. */
    override fun digestSocialSignupToken(signupToken: String): String {
        if (!isEncodedSecret(signupToken)) {
            throw MateException(AuthenticationErrorCode.SOCIAL_SIGNUP_INVALID)
        }
        return sha256("$SOCIAL_SIGNUP_MARKER\u0000$signupToken")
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

    /** refresh token 생성과 제출 검증이 같은 domain-separated SHA-256 입력을 사용하게 한다. */
    private fun refreshDigest(
        sessionId: UUID,
        secret: String,
    ): String = sha256("$REFRESH_MARKER\u0000$sessionId\u0000$secret")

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
        const val REFRESH_MARKER = "mate:auth:refresh-token:v1"
        const val SOCIAL_SIGNUP_MARKER = "mate:auth:social-signup-token:v1"
        const val SECRET_BYTES = 32
        const val ENCODED_SECRET_LENGTH = 43
        val URL_ENCODER: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
    }
}
