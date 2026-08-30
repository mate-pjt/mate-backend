package kr.co.mate.mate_api.adapter.out.security.notificationemail

import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.NotificationEmailProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

class JcaNotificationEmailVerificationSecretAdapterTest {
    @Test
    fun `generated code is zero padded and its digest matches only the same challenge and email`() {
        val adapter = adapter(code = 7)
        val verificationId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val email = Email.of("Notice@Example.com")

        val generated = adapter.generate(verificationId, email)

        assertThat(generated.value).isEqualTo("0007")
        assertThat(generated.digest).hasSize(43).matches("[A-Za-z0-9_-]{43}")
        assertThat(adapter.matches(verificationId, email, generated.value, generated.digest)).isTrue()
        assertThat(adapter.matches(UUID.randomUUID(), email, generated.value, generated.digest)).isFalse()
        assertThat(adapter.matches(verificationId, Email.of("other@example.com"), generated.value, generated.digest)).isFalse()
        assertThat(generated.toString()).doesNotContain(generated.value, generated.digest)
    }

    @Test
    fun `malformed code and digest are rejected without exposing secrets`() {
        val adapter = adapter(code = 1234)
        val verificationId = UUID.randomUUID()
        val email = Email.of("notice@example.com")
        val generated = adapter.generate(verificationId, email)

        listOf("123", "12345", "12a4", "가나다라").forEach { invalid ->
            assertThat(adapter.matches(verificationId, email, invalid, generated.digest)).isFalse()
        }
        assertThat(adapter.matches(verificationId, email, generated.value, "invalid")).isFalse()
    }

    private fun adapter(code: Int): JcaNotificationEmailVerificationSecretAdapter =
        JcaNotificationEmailVerificationSecretAdapter(
            NotificationEmailProperties(
                from = "mate@example.com",
                verificationKey = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() }),
            ),
            FixedSecureRandom(code),
        )

    private class FixedSecureRandom(
        private val code: Int,
    ) : SecureRandom() {
        override fun nextInt(bound: Int): Int {
            require(code in 0 until bound)
            return code
        }
    }
}
