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

class BusinessNumberTest {
    companion object {
        private const val VALID_RAW = "124-81-00998"
        private const val VALID_STRIPPED = "1248100998"
    }

    @Nested
    @DisplayName("정상 생성")
    inner class Create {
        @DisplayName("하이픈 포함 사업자번호를 정상적으로 생성한다")
        @Test
        fun of_withHyphen_success() {
            val bn = BusinessNumber.of(VALID_RAW)
            assertThat(bn.value).isEqualTo(VALID_STRIPPED)
        }

        @DisplayName("하이픈 없는 10자리 사업자번호를 정상적으로 생성한다")
        @Test
        fun of_withoutHyphen_success() {
            val bn = BusinessNumber.of(VALID_STRIPPED)
            assertThat(bn.value).isEqualTo(VALID_STRIPPED)
        }
    }

    @Nested
    @DisplayName("포맷팅")
    inner class Format {
        @DisplayName("formatted()는 'XXX-XX-XXXXX' 형식을 반환한다")
        @Test
        fun formatted_returnsHyphenFormat() {
            val bn = BusinessNumber.of(VALID_STRIPPED)
            assertThat(bn.formatted()).isEqualTo(VALID_RAW)
        }

        @DisplayName("toString()은 formatted()와 동일하다")
        @Test
        fun toString_equalsFormatted() {
            val bn = BusinessNumber.of(VALID_RAW)
            assertThat(bn.toString()).isEqualTo(bn.formatted())
        }
    }

    @Nested
    @DisplayName("검증 실패")
    inner class Validation {
        @DisplayName("null 또는 빈 문자열이면 예외를 던진다")
        @ParameterizedTest
        @NullAndEmptySource
        fun of_nullOrEmpty_throwsException(input: String?) {
            assertThatThrownBy { BusinessNumber.of(input) }
                .isInstanceOf(MateException::class.java)
                .hasMessageContaining("필수")
        }

        @DisplayName("10자리가 아니면 예외를 던진다")
        @ParameterizedTest
        @ValueSource(strings = ["123456789", "12345678901", "12345"])
        fun of_wrongLength_throwsException(input: String) {
            assertThatThrownBy { BusinessNumber.of(input) }
                .isInstanceOf(MateException::class.java)
                .hasMessageContaining("10자리")
        }

        @DisplayName("숫자가 아닌 문자가 포함되면 예외를 던진다")
        @ParameterizedTest
        @ValueSource(strings = ["12345678ab", "abcdefghij"])
        fun of_nonDigit_throwsException(input: String) {
            assertThatThrownBy { BusinessNumber.of(input) }
                .isInstanceOf(MateException::class.java)
        }

        @DisplayName("Modulus 10 검증에 실패하면 예외를 던진다")
        @Test
        fun of_invalidChecksum_throwsException() {
            assertThatThrownBy { BusinessNumber.of("1248100999") }
                .isInstanceOf(MateException::class.java)
                .hasMessageContaining("유효하지 않은")
        }
    }

    @Nested
    @DisplayName("동등성(equals/hashCode)")
    inner class Equality {
        @DisplayName("같은 값이면 equals가 true이다")
        @Test
        fun equals_sameValue_true() {
            val bn1 = BusinessNumber.of(VALID_RAW)
            val bn2 = BusinessNumber.of(VALID_STRIPPED)

            assertThat(bn1).isEqualTo(bn2)
            assertThat(bn1.hashCode()).isEqualTo(bn2.hashCode())
        }

        @DisplayName("다른 값이면 equals가 false이다")
        @Test
        fun equals_differentValue_false() {
            val bn1 = BusinessNumber.of(VALID_RAW)
            val bn2 = BusinessNumber.of("2208162517")

            assertThat(bn1).isNotEqualTo(bn2)
        }
    }
}
