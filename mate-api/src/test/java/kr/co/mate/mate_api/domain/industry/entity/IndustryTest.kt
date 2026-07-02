package kr.co.mate.mate_api.domain.industry.entity

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class IndustryTest {
    @Nested
    @DisplayName("생성")
    inner class Create {
        @DisplayName("나라장터 업종 코드와 업종명을 보존한다")
        @Test
        fun withCodeAndName_success() {
            val industry = Industry(code = "0037", name = "전기공사업")

            assertThat(industry.code).isEqualTo("0037")
            assertThat(industry.name).isEqualTo("전기공사업")
        }
    }
}
