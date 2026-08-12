package kr.co.mate.mate_api.global.config.properties

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration

class JwtPropertiesTest {
    @Test
    fun `current and optional previous key pairs are decoded into distinct 32 byte materials`() {
        val properties = properties(previous = JwtKeyProperties("previous-v1", KEY_B))

        assertThat(properties.currentSigningKey().key).hasSize(32)
        assertThat(properties.previousVerificationKey()?.key).hasSize(32)
        assertThat(properties.toString()).doesNotContain(KEY_A, KEY_B)
    }

    @Test
    fun `partial invalid short duplicate and malformed key configurations are rejected`() {
        listOf(
            JwtKeyProperties(null, KEY_A),
            JwtKeyProperties("previous-v1", null),
            JwtKeyProperties(" ", KEY_A),
            JwtKeyProperties("previous-v1", "not-base64!"),
            JwtKeyProperties("previous-v1", "c2hvcnQ="),
            JwtKeyProperties("current-v1", KEY_B),
            JwtKeyProperties("previous-v1", KEY_A),
        ).forEach { previous ->
            assertThatThrownBy { properties(previous = previous) }.isInstanceOf(IllegalArgumentException::class.java)
        }
        assertThatThrownBy { properties(current = JwtKeyProperties("current-v1", "c2hvcnQ=")) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { properties(validity = Duration.ofMinutes(31)) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun properties(
        validity: Duration = Duration.ofMinutes(30),
        current: JwtKeyProperties = JwtKeyProperties("current-v1", KEY_A),
        previous: JwtKeyProperties? = null,
    ) = JwtProperties("mate-api", "mate-web", validity, current, previous)

    private companion object {
        const val KEY_A = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        const val KEY_B = "ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8="
    }
}
