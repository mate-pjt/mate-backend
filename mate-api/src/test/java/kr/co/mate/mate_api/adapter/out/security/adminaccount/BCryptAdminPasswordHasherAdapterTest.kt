package kr.co.mate.mate_api.adapter.out.security.adminaccount

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import java.security.SecureRandom

class BCryptAdminPasswordHasherAdapterTest {
    private val hasher = BCryptAdminPasswordHasherAdapter(BCryptPasswordEncoder(), SecureRandom())

    @Test
    fun `해시는 원문을 담지 않고 같은 원문만 맞는다`() {
        val hash = hasher.hash("correct-horse-battery")

        assertThat(hash).startsWith("$2").doesNotContain("correct-horse-battery")
        assertThat(hasher.hash("correct-horse-battery")).isNotEqualTo(hash)
        assertThat(hasher.matches("correct-horse-battery", hash)).isTrue()
        assertThat(hasher.matches("correct-horse-batterx", hash)).isFalse()
        assertThat(hasher.matchesNothing("correct-horse-battery")).isFalse()
    }

    @Test
    fun `72바이트를 넘는 값은 해시하지 않고 비교하면 항상 틀린다`() {
        val long = "가".repeat(25)

        assertThatThrownBy { hasher.hash(long) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(hasher.matches(long, hasher.hash("correct-horse-battery"))).isFalse()
        assertThat(hasher.matchesNothing(long)).isFalse()
    }

    @Test
    fun `임시 비밀번호는 헷갈리는 글자 없는 16자이고 매번 다르다`() {
        val generated = List(50) { hasher.generateTemporary() }

        assertThat(generated).allSatisfy { assertThat(it).matches("[A-HJ-NP-Za-km-z2-9]{16}") }
        assertThat(generated.toSet()).hasSize(50)
    }
}
