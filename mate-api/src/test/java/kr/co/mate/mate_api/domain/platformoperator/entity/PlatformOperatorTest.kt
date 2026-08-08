package kr.co.mate.mate_api.domain.platformoperator.entity

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class PlatformOperatorTest {
    @Test
    @DisplayName("loginId는 trim 후 Locale.ROOT 기준 소문자로 정규화한다")
    fun create_mixedCaseLoginId_normalizesLoginId() {
        val operator = operator(loginId = "  Mate.Operator  ")

        assertThat(operator.loginId).isEqualTo("mate.operator")
    }

    @Test
    @DisplayName("loginId는 이메일 형식이 아닌 값도 허용한다")
    fun create_nonEmailLoginId_preservesNormalizedValue() {
        val operator = operator(loginId = "운영자_01")

        assertThat(operator.loginId).isEqualTo("운영자_01")
    }

    @Test
    @DisplayName("loginId는 blank이거나 100자를 초과하면 거부한다")
    fun create_invalidLoginId_throwsInvalidInput() {
        listOf("   ", "a".repeat(101)).forEach { invalidLoginId ->
            assertInvalidInput { operator(loginId = invalidLoginId) }
        }
    }

    @Test
    @DisplayName("passwordHash는 앞뒤 공백을 변경하지 않는다")
    fun create_passwordHashWithOuterSpaces_preservesOriginalValue() {
        val operator = operator(passwordHash = "  encoded-hash  ")

        assertThat(operator.passwordHash).isEqualTo("  encoded-hash  ")
    }

    @Test
    @DisplayName("passwordHash는 blank이거나 255자를 초과하면 거부한다")
    fun create_invalidPasswordHash_throwsInvalidInput() {
        listOf("   ", "a".repeat(256)).forEach { invalidPasswordHash ->
            assertInvalidInput { operator(passwordHash = invalidPasswordHash) }
        }
    }

    @Test
    @DisplayName("name은 앞뒤 공백을 제거한 1자 이상 50자 이하 값으로 보존한다")
    fun create_nameWithOuterSpaces_normalizesName() {
        val operator = operator(name = "  Mate 운영자  ")

        assertThat(operator.name).isEqualTo("Mate 운영자")
    }

    @Test
    @DisplayName("name은 trim 결과가 blank이거나 50자를 초과하면 거부한다")
    fun create_invalidName_throwsInvalidInput() {
        listOf("   ", "가".repeat(51)).forEach { invalidName ->
            assertInvalidInput { operator(name = invalidName) }
        }
    }

    private fun operator(
        loginId: String = "mate.operator",
        passwordHash: String = "encoded-hash",
        name: String = "Mate 운영자",
    ): PlatformOperator =
        PlatformOperator(
            loginId = loginId,
            passwordHash = passwordHash,
            name = name,
        )

    private fun assertInvalidInput(action: () -> Unit) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
    }
}
