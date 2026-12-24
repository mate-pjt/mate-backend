package kr.co.mate.mate_api.adapter.out.security.auth

import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.ParsedRefreshToken
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Java 표준 암호 기능으로 추측하기 어려운 refresh token을 생성하고 갱신한다. */
@Component
class JcaAuthenticationSecretAdapter(
    private val secureRandom: SecureRandom,
    jwtProperties: JwtProperties,
) : AuthenticationSecretPort {
    // JWT 서명 key를 그대로 쓰지 않고 갱신 전용 key를 따로 만들어 두 용도의 결과가 섞이지 않게 한다.
    private val rotationKey = hmacSha256(jwtProperties.currentSigningKey().key, ROTATION_KEY_MARKER)

    /** session ID와 새 256비트 secret을 cookie 원문으로 묶고 용도 구분된 SHA-256 검증값만 DB에 저장하게 한다. */
    override fun generateRefreshToken(sessionId: UUID): GeneratedRefreshToken {
        val secret = URL_ENCODER.encodeToString(ByteArray(SECRET_BYTES).also(secureRandom::nextBytes))
        return refreshToken(sessionId, secret)
    }

    /** 직전 token 전체를 갱신 전용 key로 HMAC-SHA256 처리한 256비트 값을 다음 secret으로 쓴다. */
    override fun nextRefreshToken(currentToken: String): GeneratedRefreshToken {
        val sessionId = UUID.fromString(currentToken.substringBefore('.'))
        return refreshToken(sessionId, URL_ENCODER.encodeToString(hmacSha256(rotationKey, currentToken)))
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

    /** session ID와 secret을 cookie 원문과 저장용 검증값으로 묶는다. */
    private fun refreshToken(
        sessionId: UUID,
        secret: String,
    ) = GeneratedRefreshToken(sessionId, "$sessionId.$secret", refreshDigest(sessionId, secret))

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

    /** 서버 비밀키를 아는 쪽만 다시 계산할 수 있는 256비트 값을 만든다. */
    private fun hmacSha256(
        key: ByteArray,
        value: String,
    ): ByteArray =
        Mac
            .getInstance(HMAC_ALGORITHM)
            .apply { init(SecretKeySpec(key, HMAC_ALGORITHM)) }
            .doFinal(value.toByteArray(StandardCharsets.UTF_8))

    /** Locale이나 Unicode 분류에 기대지 않고 토큰에 허용된 ASCII 영문·숫자만 판정한다. */
    private fun Char.isAsciiLetterOrDigit(): Boolean = this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9'

    private companion object {
        const val REFRESH_MARKER = "mate:auth:refresh-token:v1"
        const val ROTATION_KEY_MARKER = "mate:auth:refresh-token-rotation:v1"
        const val HMAC_ALGORITHM = "HmacSHA256"
        const val SECRET_BYTES = 32
        const val ENCODED_SECRET_LENGTH = 43
        val URL_ENCODER: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
    }
}
