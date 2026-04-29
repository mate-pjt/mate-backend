package kr.co.mate.mate_api.domain.common.vo;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EmailTest {

    @Nested
    @DisplayName("정상 생성")
    class Create {

        @DisplayName("일반 이메일을 정상적으로 생성한다")
        @Test
        void of_validEmail_success() {
            Email email = Email.of("user@example.com");

            assertThat(email.getValue()).isEqualTo("user@example.com");
        }

        @DisplayName("대문자가 포함된 이메일을 소문자로 정규화한다")
        @Test
        void of_upperCaseEmail_normalizedToLowerCase() {
            Email email = Email.of("User@Example.COM");

            assertThat(email.getValue()).isEqualTo("user@example.com");
        }

        @DisplayName("앞뒤 공백이 포함된 이메일을 정상 처리한다")
        @Test
        void of_emailWithSpaces_trimmed() {
            Email email = Email.of("  user@example.com  ");

            assertThat(email.getValue()).isEqualTo("user@example.com");
        }
    }

    @Nested
    @DisplayName("헬퍼 메서드")
    class Helpers {

        @DisplayName("localPart()는 '@' 앞부분을 반환한다")
        @Test
        void localPart_returnsBeforeAt() {
            Email email = Email.of("admin@mate.co.kr");

            assertThat(email.localPart()).isEqualTo("admin");
        }

        @DisplayName("domain()은 '@' 뒷부분을 반환한다")
        @Test
        void domain_returnsAfterAt() {
            Email email = Email.of("admin@mate.co.kr");

            assertThat(email.domain()).isEqualTo("mate.co.kr");
        }
    }

    @Nested
    @DisplayName("검증 실패")
    class Validation {

        @DisplayName("null 또는 빈 문자열이면 예외를 던진다")
        @ParameterizedTest
        @NullAndEmptySource
        void of_nullOrEmpty_throwsException(String input) {
            assertThatThrownBy(() -> Email.of(input))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("필수");
        }

        @DisplayName("유효하지 않은 이메일 형식이면 예외를 던진다")
        @ParameterizedTest
        @ValueSource(strings = {"plaintext", "@nodomain", "user@", "user@.com", "user@domain", "user@@double.com"})
        void of_invalidFormat_throwsException(String input) {
            assertThatThrownBy(() -> Email.of(input))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("유효하지 않은");
        }
    }

    @Nested
    @DisplayName("동등성(equals/hashCode)")
    class Equality {

        @DisplayName("같은 이메일(대소문자 무관)이면 equals가 true이다")
        @Test
        void equals_sameValueDifferentCase_true() {
            Email e1 = Email.of("User@Example.COM");
            Email e2 = Email.of("user@example.com");

            assertThat(e1).isEqualTo(e2);
            assertThat(e1.hashCode()).isEqualTo(e2.hashCode());
        }

        @DisplayName("다른 이메일이면 equals가 false이다")
        @Test
        void equals_differentValue_false() {
            Email e1 = Email.of("user1@example.com");
            Email e2 = Email.of("user2@example.com");

            assertThat(e1).isNotEqualTo(e2);
        }
    }
}
