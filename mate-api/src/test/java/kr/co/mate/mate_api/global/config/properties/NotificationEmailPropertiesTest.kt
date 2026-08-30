package kr.co.mate.mate_api.global.config.properties

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.util.Base64

class NotificationEmailPropertiesTest {
    @Test
    fun `a base64 encoded 32 byte verification key is accepted and copied`() {
        val encoded = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
        val properties = NotificationEmailProperties("mate@example.com", encoded)

        val first = properties.verificationKey()
        first[0] = 99

        assertThat(properties.verificationKey()).isEqualTo(ByteArray(32) { it.toByte() })
    }

    @Test
    fun `missing malformed or short verification keys fail fast`() {
        listOf("", "not-base64", Base64.getEncoder().encodeToString(ByteArray(31))).forEach { invalid ->
            assertThatThrownBy { NotificationEmailProperties("mate@example.com", invalid) }
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessage("verificationKey는 Base64로 인코딩한 32바이트 값이어야 합니다.")
        }
    }
}
