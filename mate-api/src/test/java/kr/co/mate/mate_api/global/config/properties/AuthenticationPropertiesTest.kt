package kr.co.mate.mate_api.global.config.properties

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration

class AuthenticationPropertiesTest {
    @Test
    fun `authentication transaction validities accept positive durations`() {
        val properties = AuthenticationProperties(Duration.ofDays(7), Duration.ofMinutes(15))

        assertThat(properties.refreshSessionValidity).isEqualTo(Duration.ofDays(7))
        assertThat(properties.socialSignupValidity).isEqualTo(Duration.ofMinutes(15))
        assertThat(properties.oauthSessionCompletionValidity).isEqualTo(Duration.ofMinutes(5))
    }

    @Test
    fun `zero or negative validity is rejected`() {
        assertThatThrownBy { AuthenticationProperties(Duration.ZERO, Duration.ofMinutes(15)) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { AuthenticationProperties(Duration.ofDays(7), Duration.ofSeconds(-1)) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            AuthenticationProperties(Duration.ofDays(7), Duration.ofMinutes(15), Duration.ZERO)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
