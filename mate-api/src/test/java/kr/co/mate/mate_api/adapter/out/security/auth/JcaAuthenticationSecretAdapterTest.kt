package kr.co.mate.mate_api.adapter.out.security.auth

import kr.co.mate.mate_api.domain.auth.enums.AuthRateLimitScope
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.config.properties.RateLimitProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.security.SecureRandom
import java.time.Duration
import java.util.UUID

class JcaAuthenticationSecretAdapterTest {
    @Test
    fun `verification code is locale independent four digit string including leading zero boundaries`() {
        listOf(0 to "0000", 123 to "0123", 9999 to "9999").forEach { (number, expected) ->
            val adapter = JcaAuthenticationSecretAdapter(properties(), FixedSecureRandom(number))
            assertThat(adapter.generateVerificationCode(VERIFICATION_ID, EMAIL).value).isEqualTo(expected)
        }
    }

    @Test
    fun `rate limit HMAC matches known vector and domains separate challenge digests`() {
        val adapter = JcaAuthenticationSecretAdapter(properties(), FixedSecureRandom(123))
        assertThat(adapter.digestRateLimitSubject(AuthRateLimitScope.EMAIL_SEND_HOURLY, EMAIL.value))
            .isEqualTo("RDAsuVGXbo42cjjmHZu_mnvCAZScT0QUFQjsSgRmfs8")

        val first = adapter.generateVerificationCode(VERIFICATION_ID, EMAIL)
        val second = adapter.generateVerificationCode(UUID.randomUUID(), EMAIL)
        assertThat(first.digest).isNotEqualTo(second.digest)
        assertThat(first.digest).isNotEqualTo(adapter.digestRateLimitSubject(AuthRateLimitScope.EMAIL_SEND_HOURLY, EMAIL.value))
        assertThat(adapter.matchesVerificationCode(VERIFICATION_ID, EMAIL, "0123", first.digest)).isTrue()
        assertThat(first.toString()).doesNotContain(first.value, first.digest)
    }

    @Test
    fun `signup token is a 32 byte URL safe secret and invalid formats are rejected before digesting`() {
        val adapter = JcaAuthenticationSecretAdapter(properties(), FixedSecureRandom(123))

        val generated = adapter.generateSignupToken()

        assertThat(generated.value).hasSize(43).matches("[A-Za-z0-9_-]{43}")
        assertThat(adapter.digestSignupToken(generated.value)).isEqualTo(generated.digest)
        assertThat(generated.toString()).doesNotContain(generated.value, generated.digest)
        listOf(
            "A".repeat(42),
            "A".repeat(44),
            "A".repeat(42) + "=",
            "A".repeat(42) + "+",
            "가".repeat(43),
        ).forEach { invalid ->
            assertThatThrownBy { adapter.digestSignupToken(invalid) }.hasMessageNotContaining(invalid)
        }
    }

    @Test
    fun `refresh token combines session id with a 32 byte secret and uses the approved digest vector`() {
        val adapter = JcaAuthenticationSecretAdapter(properties(), FixedSecureRandom(123))
        val sessionId = UUID.fromString("00000000-0000-0000-0000-000000000002")

        val generated = adapter.generateRefreshToken(sessionId)

        assertThat(generated.value)
            .isEqualTo("$sessionId.AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8")
        assertThat(generated.digest).isEqualTo("uEadtWOW3hXjfMf7OPcVsRpweN-PW25IAezyLFx0wcI")
        assertThat(generated.toString()).doesNotContain(generated.value, generated.digest)
    }

    @Test
    fun `refresh token parser is strict and digest comparison rejects malformed values`() {
        val adapter = JcaAuthenticationSecretAdapter(properties(), FixedSecureRandom(123))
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

    private fun properties() =
        AuthenticationProperties(
            Duration.ofMinutes(3),
            Duration.ofMinutes(10),
            Duration.ofSeconds(60),
            "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
            "ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8=",
            "test@mate.local",
            RateLimitProperties(5, 10, 30, 100, 50, Duration.ofMinutes(10), 5, 50, Duration.ofMinutes(15)),
        )

    private class FixedSecureRandom(
        private val number: Int,
    ) : SecureRandom() {
        override fun nextInt(bound: Int): Int = number

        override fun nextBytes(bytes: ByteArray) = bytes.indices.forEach { bytes[it] = it.toByte() }
    }

    companion object {
        private val VERIFICATION_ID = UUID.fromString("00000000-0000-0000-0000-000000000001")
        private val EMAIL = Email.of("user@example.com")
    }
}
