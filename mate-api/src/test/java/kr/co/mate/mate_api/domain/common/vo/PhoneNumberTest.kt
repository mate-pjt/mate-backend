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

class PhoneNumberTest {
    @Nested
    @DisplayName("정상 생성")
    inner class Create {
        @DisplayName("휴대폰 번호(하이픈 포함)를 정상적으로 생성한다")
        @Test
        fun of_mobileWithHyphen_success() {
            val phone = PhoneNumber.of("010-1234-5678")
            assertThat(phone.value).isEqualTo("01012345678")
        }

        @DisplayName("휴대폰 번호(하이픈 없이)를 정상적으로 생성한다")
        @Test
        fun of_mobileWithoutHyphen_success() {
            val phone = PhoneNumber.of("01012345678")
            assertThat(phone.value).isEqualTo("01012345678")
        }

        @DisplayName("서울 지역번호(02)를 정상적으로 생성한다")
        @Test
        fun of_seoulLandline_success() {
            val phone = PhoneNumber.of("02-1234-5678")
            assertThat(phone.value).isEqualTo("0212345678")
        }

        @DisplayName("지방 지역번호(031)를 정상적으로 생성한다")
        @Test
        fun of_regionalLandline_success() {
            val phone = PhoneNumber.of("031-123-4567")
            assertThat(phone.value).isEqualTo("0311234567")
        }

        @DisplayName("공백이 포함된 번호도 정상 처리한다")
        @Test
        fun of_withSpaces_success() {
            val phone = PhoneNumber.of("010 1234 5678")
            assertThat(phone.value).isEqualTo("01012345678")
        }
    }

    @Nested
    @DisplayName("포맷팅")
    inner class Format {
        @DisplayName("휴대폰 formatted()는 'XXX-XXXX-XXXX' 형식을 반환한다")
        @Test
        fun formatted_mobile_returnsCorrectFormat() {
            val phone = PhoneNumber.of("01012345678")
            assertThat(phone.formatted()).isEqualTo("010-1234-5678")
        }

        @DisplayName("서울 유선 formatted()는 'XX-XXXX-XXXX' 형식을 반환한다")
        @Test
        fun formatted_seoulLandline_returnsCorrectFormat() {
            val phone = PhoneNumber.of("0212345678")
            assertThat(phone.formatted()).isEqualTo("02-1234-5678")
        }
    }

    @Nested
    @DisplayName("검증 실패")
    inner class Validation {
        @DisplayName("null 또는 빈 문자열이면 예외를 던진다")
        @ParameterizedTest
        @NullAndEmptySource
        fun of_nullOrEmpty_throwsException(input: String?) {
            assertThatThrownBy { PhoneNumber.of(input) }
                .isInstanceOf(MateException::class.java)
                .hasMessageContaining("필수")
        }

        @DisplayName("유효하지 않은 전화번호 형식이면 예외를 던진다")
        @ParameterizedTest
        @ValueSource(strings = ["12345", "abcdefghijk", "0901234567", "111-2222-3333"])
        fun of_invalidFormat_throwsException(input: String) {
            assertThatThrownBy { PhoneNumber.of(input) }
                .isInstanceOf(MateException::class.java)
                .hasMessageContaining("유효하지 않은")
        }
    }

    @Nested
    @DisplayName("동등성(equals/hashCode)")
    inner class Equality {
        @DisplayName("같은 번호면 equals가 true이다")
        @Test
        fun equals_sameValue_true() {
            val p1 = PhoneNumber.of("010-1234-5678")
            val p2 = PhoneNumber.of("01012345678")

            assertThat(p1).isEqualTo(p2)
            assertThat(p1.hashCode()).isEqualTo(p2.hashCode())
        }

        @DisplayName("다른 번호면 equals가 false이다")
        @Test
        fun equals_differentValue_false() {
            val p1 = PhoneNumber.of("010-1234-5678")
            val p2 = PhoneNumber.of("010-9999-8888")

            assertThat(p1).isNotEqualTo(p2)
        }
    }
}
