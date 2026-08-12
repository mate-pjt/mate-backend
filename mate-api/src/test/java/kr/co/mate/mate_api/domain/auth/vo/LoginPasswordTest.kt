package kr.co.mate.mate_api.domain.auth.vo

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class LoginPasswordTest {
    @Test
    fun `policy violation remains available for dummy bcrypt without throwing`() {
        val raw = "한".repeat(100)

        val password = LoginPassword.of(raw)

        assertThat(password.value).isEqualTo(raw)
        assertThat(password.policySatisfied).isFalse()
    }

    @Test
    fun `policy compliant password is marked valid and string output is redacted`() {
        val raw = "Password1!"

        val password = LoginPassword.of(raw)

        assertThat(password.policySatisfied).isTrue()
        assertThat(password.toString()).isEqualTo("LoginPassword([REDACTED])")
        assertThat(password.toString()).doesNotContain(raw)
    }
}
