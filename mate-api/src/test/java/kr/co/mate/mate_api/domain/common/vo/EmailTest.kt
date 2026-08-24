package kr.co.mate.mate_api.domain.common.vo

import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullAndEmptySource
import org.junit.jupiter.params.provider.ValueSource

class EmailTest {
    @Nested
    @DisplayName("정상 생성")
    inner class Create {
        @DisplayName("일반 이메일을 정상적으로 생성한다")
        @Test
        fun of_validEmail_success() {
            val email = Email.of("user@example.com")
            assertThat(email.value).isEqualTo("user@example.com")
        }

        @DisplayName("대문자가 포함된 이메일을 소문자로 정규화한다")
        @Test
        fun of_upperCaseEmail_normalizedToLowerCase() {
            val email = Email.of("User@Example.COM")
            assertThat(email.value).isEqualTo("user@example.com")
        }

        @DisplayName("앞뒤 공백이 포함된 이메일을 정상 처리한다")
        @Test
        fun of_emailWithSpaces_trimmed() {
            val email = Email.of("  user@example.com  ")
            assertThat(email.value).isEqualTo("user@example.com")
        }

        @Test
        fun `254 character email is accepted`() {
            val raw = "a".repeat(242) + "@example.com"

            assertThat(Email.of(raw).value).hasSize(254)
        }
    }

    @Nested
    @DisplayName("헬퍼 메서드")
    inner class Helpers {
        @DisplayName("localPart()는 '@' 앞부분을 반환한다")
        @Test
        fun localPart_returnsBeforeAt() {
            val email = Email.of("admin@mate.co.kr")
            assertThat(email.localPart()).isEqualTo("admin")
        }

        @DisplayName("domain()은 '@' 뒷부분을 반환한다")
        @Test
        fun domain_returnsAfterAt() {
            val email = Email.of("admin@mate.co.kr")
            assertThat(email.domain()).isEqualTo("mate.co.kr")
        }
    }

    @Nested
    @DisplayName("검증 실패")
    inner class Validation {
        @DisplayName("null 또는 빈 문자열이면 예외를 던진다")
        @ParameterizedTest
        @NullAndEmptySource
        fun of_nullOrEmpty_throwsException(input: String?) {
            assertThatThrownBy { Email.of(input) }
                .isInstanceOf(MateException::class.java)
                .hasMessageContaining("필수")
        }

        @DisplayName("유효하지 않은 이메일 형식이면 예외를 던진다")
        @ParameterizedTest
        @ValueSource(strings = ["plaintext", "@nodomain", "user@", "user@.com", "user@domain", "user@@double.com"])
        fun of_invalidFormat_throwsException(input: String) {
            assertThatThrownBy { Email.of(input) }
                .isInstanceOf(MateException::class.java)
                .hasMessageContaining("유효하지 않은")
        }

        @Test
        fun `255 character email is rejected`() {
            val raw = "a".repeat(243) + "@example.com"

            assertThatThrownBy { Email.of(raw) }
                .isInstanceOf(MateException::class.java)
                .hasMessageContaining("유효하지 않은")
        }
    }

    @Nested
    @DisplayName("동등성(equals/hashCode)")
    inner class Equality {
        @DisplayName("같은 이메일(대소문자 무관)이면 equals가 true이다")
        @Test
        fun equals_sameValueDifferentCase_true() {
            val e1 = Email.of("User@Example.COM")
            val e2 = Email.of("user@example.com")

            assertThat(e1).isEqualTo(e2)
            assertThat(e1.hashCode()).isEqualTo(e2.hashCode())
        }

        @DisplayName("다른 이메일이면 equals가 false이다")
        @Test
        fun equals_differentValue_false() {
            val e1 = Email.of("user1@example.com")
            val e2 = Email.of("user2@example.com")

            assertThat(e1).isNotEqualTo(e2)
        }
    }
}
