package kr.co.mate.mate_api.domain.adminauth

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AdminPasswordPolicyTest {
    private fun check(
        password: String,
        current: String = "Temporary1234567",
    ) = AdminPasswordPolicy.violation(password, "super.admin@example.invalid", current)

    @Test
    fun `길이는 12자부터 64자까지 받는다`() {
        assertThat(check("a".repeat(11))).isEqualTo(AdminPasswordRule.TOO_SHORT)
        assertThat(check("a".repeat(12))).isNull()
        assertThat(check("a".repeat(64))).isNull()
        assertThat(check("a".repeat(65))).isEqualTo(AdminPasswordRule.TOO_LONG)
    }

    @Test
    fun `한글처럼 여러 바이트 글자로 72바이트를 넘으면 거절한다`() {
        assertThat(check("가".repeat(24))).isNull()
        assertThat(check("가".repeat(25))).isEqualTo(AdminPasswordRule.TOO_MANY_BYTES)
    }

    @Test
    fun `로그인 아이디나 이메일 앞부분을 포함하면 거절하고 대소문자는 가리지 않는다`() {
        assertThat(check("my-super.admin@example.invalid")).isEqualTo(AdminPasswordRule.CONTAINS_LOGIN_ID)
        assertThat(check("xx-SUPER.ADMIN-horse")).isEqualTo(AdminPasswordRule.CONTAINS_LOGIN_ID)
        assertThat(AdminPasswordPolicy.violation("correct-horse-battery", "ab@example.invalid", "x")).isNull()
    }

    @Test
    fun `앞뒤 공백과 지금 비밀번호와 같은 값은 거절하고 조합 규칙은 강제하지 않는다`() {
        assertThat(check(" correct-horse-battery")).isEqualTo(AdminPasswordRule.SURROUNDING_SPACE)
        assertThat(check("correct-horse-battery ")).isEqualTo(AdminPasswordRule.SURROUNDING_SPACE)
        assertThat(check("Temporary1234567")).isEqualTo(AdminPasswordRule.SAME_AS_CURRENT)
        assertThat(check("correct horse battery")).isNull()
    }
}
