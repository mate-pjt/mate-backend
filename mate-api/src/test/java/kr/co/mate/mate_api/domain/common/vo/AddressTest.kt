package kr.co.mate.mate_api.domain.common.vo

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class AddressTest {
    @Nested
    @DisplayName("생성")
    inner class Create {
        @DisplayName("모든 필드를 포함하여 Address를 생성한다")
        @Test
        fun allFields_success() {
            val address =
                Address(
                    zipCode = "06134",
                    baseAddress = "서울특별시 강남구 테헤란로",
                    detailAddress = "메이트빌딩 3층",
                )

            assertThat(address.zipCode).isEqualTo("06134")
            assertThat(address.baseAddress).isEqualTo("서울특별시 강남구 테헤란로")
            assertThat(address.detailAddress).isEqualTo("메이트빌딩 3층")
        }

        @DisplayName("상세주소 없이 Address를 생성할 수 있다")
        @Test
        fun withoutDetailAddress_success() {
            val address =
                Address(
                    zipCode = "06134",
                    baseAddress = "서울특별시 강남구 테헤란로",
                )

            assertThat(address.zipCode).isEqualTo("06134")
            assertThat(address.baseAddress).isEqualTo("서울특별시 강남구 테헤란로")
            assertThat(address.detailAddress).isNull()
        }

        @DisplayName("모든 필드가 null이어도 Address를 생성할 수 있다 (선택 필드)")
        @Test
        fun allNull_success() {
            val address = Address()

            assertThat(address.zipCode).isNull()
            assertThat(address.baseAddress).isNull()
            assertThat(address.detailAddress).isNull()
        }
    }
}
