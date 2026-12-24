package kr.co.mate.mate_api.adapter.out.security.auth

import kr.co.mate.mate_api.global.config.properties.JwtKeyProperties
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.security.SecureRandom
import java.time.Duration
import java.util.Base64
import java.util.UUID

class JcaAuthenticationSecretAdapterTest {
    @Test
    fun `refresh token combines session id with a 32 byte secret and uses the approved digest vector`() {
        val adapter = adapter()
        val sessionId = UUID.fromString("00000000-0000-0000-0000-000000000002")

        val generated = adapter.generateRefreshToken(sessionId)

        assertThat(generated.value)
            .isEqualTo("$sessionId.AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8")
        assertThat(generated.digest).isEqualTo("uEadtWOW3hXjfMf7OPcVsRpweN-PW25IAezyLFx0wcI")
        assertThat(generated.toString()).doesNotContain(generated.value, generated.digest)
    }

    @Test
    fun `refresh token parser is strict and digest comparison rejects malformed values`() {
        val adapter = adapter()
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

    @Test
    fun `다음 token은 같은 직전 token과 비밀키에서만 같은 값이 되고 형식 검증을 통과한다`() {
        val adapter = adapter()
        val current = adapter.generateRefreshToken(UUID.fromString("00000000-0000-0000-0000-000000000002"))

        val next = adapter.nextRefreshToken(current.value)

        assertThat(next.value).isNotEqualTo(current.value).isEqualTo(adapter.nextRefreshToken(current.value).value)
        assertThat(adapter.parseRefreshToken(next.value)?.digest).isEqualTo(next.digest)
        assertThat(next.sessionId).isEqualTo(current.sessionId)
        assertThat(adapter.nextRefreshToken(next.value).value).isNotEqualTo(next.value)
        assertThat(adapter(keyByte = 2).nextRefreshToken(current.value).value).isNotEqualTo(next.value)
    }

    private fun adapter(keyByte: Byte = 1): JcaAuthenticationSecretAdapter {
        val key = Base64.getEncoder().encodeToString(ByteArray(32) { keyByte })
        val properties = JwtProperties("issuer", "audience", Duration.ofMinutes(30), JwtKeyProperties("test", key))
        return JcaAuthenticationSecretAdapter(FixedSecureRandom(), properties)
    }

    private class FixedSecureRandom : SecureRandom() {
        override fun nextBytes(bytes: ByteArray) = bytes.indices.forEach { bytes[it] = it.toByte() }
    }
}
