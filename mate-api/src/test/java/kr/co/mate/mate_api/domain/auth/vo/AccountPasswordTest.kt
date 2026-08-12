package kr.co.mate.mate_api.domain.auth.vo

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class AccountPasswordTest {
    @Test
    fun `printable ASCII passwords at 8 and 16 character boundaries are accepted without normalization`() {
        val minimum = "Abcde1!~"
        val maximum = "A1!" + "x".repeat(13)
        val mixedCase = "AbCdEf1!"

        assertThat(AccountPassword.of(minimum).value).isEqualTo(minimum)
        assertThat(AccountPassword.of(maximum).value).isEqualTo(maximum)
        assertThat(AccountPassword.of(mixedCase).value).isEqualTo(mixedCase)
    }

    @Test
    fun `passwords outside length character and composition policy are rejected`() {
        listOf(
            "Abcd1!?",
            "A1!" + "x".repeat(14),
            "12345678!",
            "abcdefgh!",
            "Abcdef1 ",
            "Abcdef1\t",
            "Abcdef1\n",
            "비밀번호A1!",
        ).forEach { invalid ->
            assertThatThrownBy { AccountPassword.of(invalid) }.hasMessageNotContaining(invalid)
        }
    }

    @Test
    fun `password object string representation never exposes the original value`() {
        val raw = "Secret1!"

        assertThat(AccountPassword.of(raw).toString()).doesNotContain(raw)
    }
}
