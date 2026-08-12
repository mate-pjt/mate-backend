package kr.co.mate.mate_api.global.config.properties

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration

class AuthenticationPropertiesTest {
    @Test
    fun `invalid duration limit base64 short and equal keys are rejected`() {
        assertInvalid(Duration.ZERO, 5, KEY_A, KEY_B)
        assertInvalid(Duration.ofMinutes(3), 0, KEY_A, KEY_B)
        assertInvalid(Duration.ofMinutes(3), 5, "not-base64!", KEY_B)
        assertInvalid(Duration.ofMinutes(3), 5, "c2hvcnQ=", KEY_B)
        assertInvalid(Duration.ofMinutes(3), 5, KEY_A, KEY_A)
        assertThatThrownBy {
            RateLimitProperties(5, 10, 30, 100, 50, Duration.ofMinutes(10), 0, 50, Duration.ofMinutes(15))
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            RateLimitProperties(5, 10, 30, 100, 50, Duration.ofMinutes(10), 5, 50, Duration.ZERO)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `verification code validity accepts only whole minutes of at least one minute`() {
        assertThat(properties(Duration.ofMinutes(1)).verificationCodeValidity).isEqualTo(Duration.ofMinutes(1))
        assertThat(properties(Duration.ofMinutes(3)).verificationCodeValidity).isEqualTo(Duration.ofMinutes(3))

        assertInvalid(Duration.ofSeconds(59), 5, KEY_A, KEY_B)
        assertInvalid(Duration.ofMinutes(3).plusSeconds(30), 5, KEY_A, KEY_B)
        assertInvalid(Duration.ofMinutes(3).plusNanos(1), 5, KEY_A, KEY_B)
    }

    private fun assertInvalid(
        validity: Duration,
        limit: Int,
        verificationKey: String,
        rateKey: String,
    ) {
        assertThatThrownBy {
            AuthenticationProperties(
                validity,
                Duration.ofMinutes(10),
                Duration.ofSeconds(60),
                verificationKey,
                rateKey,
                "test@mate.local",
                RateLimitProperties(limit, 10, 30, 100, 50, Duration.ofMinutes(10), 5, 50, Duration.ofMinutes(15)),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    /** 유효시간 검증 외에는 모두 정상인 인증 설정을 만든다. */
    private fun properties(validity: Duration) =
        AuthenticationProperties(
            validity,
            Duration.ofMinutes(10),
            Duration.ofSeconds(60),
            KEY_A,
            KEY_B,
            "test@mate.local",
            RateLimitProperties(5, 10, 30, 100, 50, Duration.ofMinutes(10), 5, 50, Duration.ofMinutes(15)),
        )

    companion object {
        private const val KEY_A = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        private const val KEY_B = "ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8="
    }
}
