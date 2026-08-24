package kr.co.mate.mate_api.adapter.out.security.auth.oauth

import kr.co.mate.mate_api.global.config.properties.OAuthSecurityProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

class GoogleOAuthSecretAdapterTest {
    private val adapter = JcaOAuthSecretAdapter(OAuthSecurityProperties(KEY), SecureRandom())

    @Test
    fun `generated secrets are independent redacted and PKCE verifier decrypts only for issuing transaction`() {
        val transactionId = UUID.randomUUID()
        val generated = adapter.generateAuthorizationSecrets(transactionId)
        val verifier = adapter.decryptPkceVerifier(transactionId, generated.encryptedPkceVerifier)
        val expectedChallenge =
            Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            )

        assertThat(generated.state).hasSize(43).isNotEqualTo(generated.browserBinding).isNotEqualTo(generated.nonce)
        assertThat(generated.pkceChallenge).isEqualTo(expectedChallenge)
        assertThat(generated.toString()).doesNotContain(generated.state, generated.browserBinding, generated.nonce)
        assertThatThrownBy { adapter.decryptPkceVerifier(UUID.randomUUID(), generated.encryptedPkceVerifier) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
            }
    }

    @Test
    fun `purpose separated digests match only the same submitted secret`() {
        val generated = adapter.generateAuthorizationSecrets(UUID.randomUUID())

        assertThat(adapter.matchesDigest(adapter.digestState(generated.state), generated.stateDigest)).isTrue()
        assertThat(adapter.matchesDigest(adapter.digestBrowserBinding(generated.browserBinding), generated.browserBindingDigest)).isTrue()
        assertThat(adapter.matchesDigest(adapter.digestNonce(generated.nonce), generated.nonceDigest)).isTrue()
        assertThat(adapter.matchesDigest(adapter.digestState(generated.state), generated.nonceDigest)).isFalse()
        assertThatThrownBy { adapter.digestState("short") }.isInstanceOf(MateException::class.java)
    }

    @Test
    fun `PKCE encoder is URL safe and omits padding`() {
        val field = JcaOAuthSecretAdapter::class.java.getDeclaredField("Companion").apply { trySetAccessible() }
        val companion = field.get(null)
        val encoder = companion.javaClass.getMethod("getURL_ENCODER").invoke(companion) as Base64.Encoder

        assertThat(encoder.encodeToString(byteArrayOf(-1, -1))).isEqualTo("__8")
    }

    private companion object {
        const val KEY = "QEFCQ0RFRkdISUpLTE1OT1BRUlNUVVZXWFlaW1xdXl8="
    }
}
