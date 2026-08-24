package kr.co.mate.mate_api.adapter.out.security.auth.oauth

import kr.co.mate.mate_api.application.port.out.auth.oauth.GeneratedOAuthAuthorizationSecrets
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.global.config.properties.OAuthSecurityProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** JCA 난수·SHA-256·AES-GCM으로 OAuth secret의 생성, 검증과 PKCE verifier 암호화를 담당한다. */
@Component
class JcaOAuthSecretAdapter(
    properties: OAuthSecurityProperties,
    private val secureRandom: SecureRandom,
) : OAuthSecretPort {
    private val encryptionKey = SecretKeySpec(properties.key(), "AES")

    /** 서로 다른 256비트 secret을 만들고 DB에는 digest와 PKCE 암호문만 저장하게 한다. */
    override fun generateAuthorizationSecrets(transactionId: UUID): GeneratedOAuthAuthorizationSecrets {
        val state = randomSecret()
        val browserBinding = randomSecret()
        val nonce = randomSecret()
        val pkceVerifier = randomSecret()
        return GeneratedOAuthAuthorizationSecrets(
            state = state,
            stateDigest = digest(STATE_MARKER, state),
            browserBinding = browserBinding,
            browserBindingDigest = digest(BROWSER_MARKER, browserBinding),
            nonce = nonce,
            nonceDigest = digest(NONCE_MARKER, nonce),
            pkceChallenge = sha256(pkceVerifier),
            encryptedPkceVerifier = encryptVerifier(transactionId, pkceVerifier),
        )
    }

    /** 형식이 정확한 callback state만 DB 조회용 digest로 바꾼다. */
    override fun digestState(value: String): String = digestChecked(STATE_MARKER, value)

    /** 형식이 정확한 브라우저 cookie만 저장값과 비교할 digest로 바꾼다. */
    override fun digestBrowserBinding(value: String): String = digestChecked(BROWSER_MARKER, value)

    /** 발급 시와 같은 nonce 형식만 ID token 검증값으로 바꾼다. */
    override fun digestNonce(value: String): String = digestChecked(NONCE_MARKER, value)

    /** 잘못 인코딩된 digest는 거부하고 올바른 두 값은 timing-safe 비교한다. */
    override fun matchesDigest(
        submitted: String,
        expected: String,
    ): Boolean {
        val submittedBytes = decodeUrl(submitted) ?: return false
        val expectedBytes = decodeUrl(expected) ?: return false
        return MessageDigest.isEqual(submittedBytes, expectedBytes)
    }

    /** transaction ID를 authenticated data로 사용해 다른 요청의 PKCE 암호문 재사용을 막는다. */
    override fun decryptPkceVerifier(
        transactionId: UUID,
        encrypted: String,
    ): String {
        val parts = encrypted.split('.')
        if (parts.size != ENVELOPE_PARTS || parts[0] != ENVELOPE_VERSION) {
            throw invalidRequest()
        }
        val iv = decodeUrl(parts[1])?.takeIf { it.size == GCM_IV_BYTES } ?: throw invalidRequest()
        val ciphertext = decodeUrl(parts[2]) ?: throw invalidRequest()
        val plaintext =
            runCatching {
                Cipher.getInstance(AES_GCM).run {
                    init(Cipher.DECRYPT_MODE, encryptionKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                    updateAAD(aad(transactionId))
                    doFinal(ciphertext)
                }
            }.getOrElse { throw invalidRequest() }
        val verifier = plaintext.toString(StandardCharsets.US_ASCII)
        plaintext.fill(0)
        if (!isEncodedSecret(verifier)) {
            throw invalidRequest()
        }
        return verifier
    }

    /** callback까지 필요한 verifier를 무작위 IV와 요청 ID로 인증 암호화한다. */
    private fun encryptVerifier(
        transactionId: UUID,
        verifier: String,
    ): String {
        val iv = ByteArray(GCM_IV_BYTES).also(secureRandom::nextBytes)
        val ciphertext =
            Cipher.getInstance(AES_GCM).run {
                init(Cipher.ENCRYPT_MODE, encryptionKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                updateAAD(aad(transactionId))
                doFinal(verifier.toByteArray(StandardCharsets.US_ASCII))
            }
        return listOf(ENVELOPE_VERSION, URL_ENCODER.encodeToString(iv), URL_ENCODER.encodeToString(ciphertext)).joinToString(".")
    }

    /** 32바이트 운영체제 난수를 URL-safe padding 없는 문자열로 만든다. */
    private fun randomSecret(): String = URL_ENCODER.encodeToString(ByteArray(SECRET_BYTES).also(secureRandom::nextBytes))

    /** 외부에서 받은 secret 형식을 제한한 뒤 용도별 digest를 만든다. */
    private fun digestChecked(
        marker: String,
        value: String,
    ): String {
        if (!isEncodedSecret(value)) {
            throw invalidRequest()
        }
        return digest(marker, value)
    }

    /** 같은 원문도 state·cookie·nonce 사이에서 검증값이 재사용되지 않게 용도를 구분한다. */
    private fun digest(
        marker: String,
        value: String,
    ): String = sha256("$marker\u0000$value")

    /** SHA-256 결과를 URL-safe padding 없는 문자열로 반환한다. */
    private fun sha256(value: String): String =
        URL_ENCODER.encodeToString(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8)))

    /** AES-GCM 암호문을 발급 요청에 묶는 추가 인증 데이터다. */
    private fun aad(transactionId: UUID): ByteArray = "$PKCE_MARKER\u0000$transactionId".toByteArray(StandardCharsets.UTF_8)

    /** OAuth secret이 정확한 URL-safe 256비트 값인지 확인한다. */
    private fun isEncodedSecret(value: String): Boolean =
        value.length == ENCODED_SECRET_LENGTH &&
            value.all { it.isAsciiLetterOrDigit() || it == '_' || it == '-' } &&
            decodeUrl(value)?.size == SECRET_BYTES

    /** URL-safe Base64를 예외 없이 해석한다. */
    private fun decodeUrl(value: String): ByteArray? = runCatching { Base64.getUrlDecoder().decode(value) }.getOrNull()

    /** Unicode 분류와 무관한 OAuth Base64 URL 문자 범위를 확인한다. */
    private fun Char.isAsciiLetterOrDigit(): Boolean = this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9'

    /** 암호문·secret 형식 오류를 외부에 동일한 OAuth 요청 오류로 숨긴다. */
    private fun invalidRequest(): MateException = MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)

    private companion object {
        const val STATE_MARKER = "mate:oauth:state:v1"
        const val BROWSER_MARKER = "mate:oauth:browser-binding:v1"
        const val NONCE_MARKER = "mate:oauth:nonce:v1"
        const val PKCE_MARKER = "mate:oauth:pkce:v1"
        const val ENVELOPE_VERSION = "v1"
        const val ENVELOPE_PARTS = 3
        const val SECRET_BYTES = 32
        const val ENCODED_SECRET_LENGTH = 43
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val AES_GCM = "AES/GCM/NoPadding"
        val URL_ENCODER: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
    }
}
