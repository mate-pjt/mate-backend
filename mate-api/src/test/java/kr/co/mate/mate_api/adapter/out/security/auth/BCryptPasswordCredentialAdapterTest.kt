package kr.co.mate.mate_api.adapter.out.security.auth

import kr.co.mate.mate_api.domain.auth.vo.AccountPassword
import kr.co.mate.mate_api.domain.auth.vo.LoginPassword
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class BCryptPasswordCredentialAdapterTest {
    private val adapter = BCryptPasswordCredentialAdapter()

    @Test
    fun `account password uses bcrypt cost 12 and a new salt for every hash`() {
        val password = AccountPassword.of("Password1!")

        val first = adapter.hash(password)
        val second = adapter.hash(password)

        assertThat(first.value).startsWith("\$2a\$12\$")
        assertThat(second.value).startsWith("\$2a\$12\$")
        assertThat(first.value).isNotEqualTo(second.value)
        assertThat(adapter.matchesForLogin(LoginPassword.of(password.value), first.value)).isTrue()
        assertThat(adapter.matchesForLogin(LoginPassword.of("Different1!"), first.value)).isFalse()
        assertThat(first.toString()).doesNotContain(first.value, password.value)
    }

    @Test
    fun `policy violation and oversized login password use dummy bcrypt without throwing`() {
        val invalid = LoginPassword.of("한".repeat(100))

        assertThat(invalid.policySatisfied).isFalse()
        assertThat(adapter.matchesForLogin(invalid, adapter.hash(AccountPassword.of("Password1!")).value)).isTrue()
        assertThat(invalid.toString()).doesNotContain(invalid.value)
    }
}
