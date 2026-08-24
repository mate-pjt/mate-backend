package kr.co.mate.mate_api.adapter.out.security.auth

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.security.SecureRandom
import java.util.UUID

class JcaAuthenticationSecretAdapterTest {
    @Test
    fun `social signup token is a 32 byte URL safe secret and invalid formats are rejected before digesting`() {
        val adapter = JcaAuthenticationSecretAdapter(FixedSecureRandom())

        val generated = adapter.generateSocialSignupToken()

        assertThat(generated.value).hasSize(43).matches("[A-Za-z0-9_-]{43}")
        assertThat(adapter.digestSocialSignupToken(generated.value)).isEqualTo(generated.digest)
        assertThat(generated.toString()).doesNotContain(generated.value, generated.digest)
        listOf(
            "A".repeat(42),
            "A".repeat(44),
            "A".repeat(42) + "=",
            "A".repeat(42) + "+",
            "가".repeat(43),
        ).forEach { invalid ->
            assertThatThrownBy { adapter.digestSocialSignupToken(invalid) }.hasMessageNotContaining(invalid)
        }
    }

    @Test
    fun `refresh token combines session id with a 32 byte secret and uses the approved digest vector`() {
        val adapter = JcaAuthenticationSecretAdapter(FixedSecureRandom())
        val sessionId = UUID.fromString("00000000-0000-0000-0000-000000000002")

        val generated = adapter.generateRefreshToken(sessionId)

        assertThat(generated.value)
            .isEqualTo("$sessionId.AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8")
        assertThat(generated.digest).isEqualTo("uEadtWOW3hXjfMf7OPcVsRpweN-PW25IAezyLFx0wcI")
        assertThat(generated.toString()).doesNotContain(generated.value, generated.digest)
    }

    @Test
    fun `refresh token parser is strict and digest comparison rejects malformed values`() {
        val adapter = JcaAuthenticationSecretAdapter(FixedSecureRandom())
        val sessionId = UUID.fromString("00000000-0000-0000-0000-000000000002")
        val generated = adapter.generateRefreshToken(sessionId)

        val parsed = adapter.parseRefreshToken(generated.value)

        assertThat(parsed?.sessionId).isEqualTo(sessionId)
        assertThat(parsed?.digest).isEqualTo(generated.digest)
        assertThat(adapter.matchesRefreshTokenDigest(parsed!!.digest, generated.digest)).isTrue()
        assertThat(adapter.matchesRefreshTokenDigest("invalid", generated.digest)).isFalse()
        assertThat(adapter.matchesRefreshTokenDigest(parsed.digest, "invalid")).isFalse()
        assertThat(parsed.toString()).doesNotContain(parsed.digest, generated.value)

        listOf(
            "",
            sessionId.toString(),
            "$sessionId.${"A".repeat(42)}",
            "$sessionId.${"A".repeat(44)}",
            "$sessionId.${"A".repeat(42)}=",
            "$sessionId.${"A".repeat(43)}.extra",
            "not-a-uuid.${"A".repeat(43)}",
        ).forEach { invalid ->
            assertThat(adapter.parseRefreshToken(invalid)).isNull()
        }
    }

    private class FixedSecureRandom : SecureRandom() {
        override fun nextBytes(bytes: ByteArray) = bytes.indices.forEach { bytes[it] = it.toByte() }
    }
}
