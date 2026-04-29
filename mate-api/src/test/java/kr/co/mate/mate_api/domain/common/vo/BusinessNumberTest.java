package kr.co.mate.mate_api.domain.common.vo;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BusinessNumberTest {

    // 국세청 공개 유효 사업자번호 예시
    private static final String VALID_RAW = "124-81-00998";
    private static final String VALID_STRIPPED = "1248100998";

    @Nested
    @DisplayName("정상 생성")
    class Create {

        @DisplayName("하이픈 포함 사업자번호를 정상적으로 생성한다")
        @Test
        void of_withHyphen_success() {
            BusinessNumber bn = BusinessNumber.of(VALID_RAW);

            assertThat(bn.getValue()).isEqualTo(VALID_STRIPPED);
        }

        @DisplayName("하이픈 없는 10자리 사업자번호를 정상적으로 생성한다")
        @Test
        void of_withoutHyphen_success() {
            BusinessNumber bn = BusinessNumber.of(VALID_STRIPPED);

            assertThat(bn.getValue()).isEqualTo(VALID_STRIPPED);
        }
    }

    @Nested
    @DisplayName("포맷팅")
    class Format {

        @DisplayName("formatted()는 'XXX-XX-XXXXX' 형식을 반환한다")
        @Test
        void formatted_returnsHyphenFormat() {
            BusinessNumber bn = BusinessNumber.of(VALID_STRIPPED);

            assertThat(bn.formatted()).isEqualTo(VALID_RAW);
        }

        @DisplayName("toString()은 formatted()와 동일하다")
        @Test
        void toString_equalsFormatted() {
            BusinessNumber bn = BusinessNumber.of(VALID_RAW);

            assertThat(bn.toString()).isEqualTo(bn.formatted());
        }
    }

    @Nested
    @DisplayName("검증 실패")
    class Validation {

        @DisplayName("null 또는 빈 문자열이면 예외를 던진다")
        @ParameterizedTest
        @NullAndEmptySource
        void of_nullOrEmpty_throwsException(String input) {
            assertThatThrownBy(() -> BusinessNumber.of(input))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("필수");
        }

        @DisplayName("10자리가 아니면 예외를 던진다")
        @ParameterizedTest
        @ValueSource(strings = {"123456789", "12345678901", "12345"})
        void of_wrongLength_throwsException(String input) {
            assertThatThrownBy(() -> BusinessNumber.of(input))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("10자리");
        }

        @DisplayName("숫자가 아닌 문자가 포함되면 예외를 던진다")
        @ParameterizedTest
        @ValueSource(strings = {"12345678ab", "abcdefghij"})
        void of_nonDigit_throwsException(String input) {
            assertThatThrownBy(() -> BusinessNumber.of(input))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @DisplayName("Modulus 10 검증에 실패하면 예외를 던진다")
        @Test
        void of_invalidChecksum_throwsException() {
            // 마지막 자리를 변경하여 체크섬 불일치
            assertThatThrownBy(() -> BusinessNumber.of("1248100999"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("유효하지 않은");
        }
    }

    @Nested
    @DisplayName("동등성(equals/hashCode)")
    class Equality {

        @DisplayName("같은 값이면 equals가 true이다")
        @Test
        void equals_sameValue_true() {
            BusinessNumber bn1 = BusinessNumber.of(VALID_RAW);
            BusinessNumber bn2 = BusinessNumber.of(VALID_STRIPPED);

            assertThat(bn1).isEqualTo(bn2);
            assertThat(bn1.hashCode()).isEqualTo(bn2.hashCode());
        }

        @DisplayName("다른 값이면 equals가 false이다")
        @Test
        void equals_differentValue_false() {
            BusinessNumber bn1 = BusinessNumber.of(VALID_RAW);
            // 다른 유효한 사업자번호
            BusinessNumber bn2 = BusinessNumber.of("2208162517");

            assertThat(bn1).isNotEqualTo(bn2);
        }
    }
}
