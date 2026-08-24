package kr.co.mate.mate_api.domain.companymembership.vo

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class CompanyPositionNameTest {
    @Test
    @DisplayName("일반 직급은 앞뒤 공백을 제거한 이름으로 생성한다")
    fun custom_validName_returnsNormalizedValue() {
        assertThat(CompanyPositionName.custom("  매니저  ").value).isEqualTo("매니저")
        assertThat(CompanyPositionName.custom(CompanyPositionName.LEGACY_UNSPECIFIED_NAME).value)
            .isEqualTo(CompanyPositionName.LEGACY_UNSPECIFIED_NAME)
    }

    @Test
    @DisplayName("대표자 system 직급은 고정된 예약 이름을 사용한다")
    fun representative_returnsSystemName() {
        assertThat(CompanyPositionName.representative().value).isEqualTo(CompanyPositionName.REPRESENTATIVE_NAME)
    }

    @Test
    @DisplayName("빈 값, 길이 초과, 제어 문자와 대표자 예약 이름은 일반 직급으로 거부한다")
    fun custom_invalidNames_throwsInvalidInput() {
        listOf("   ", "가".repeat(31), "개발\n팀", "대표자").forEach { invalidName ->
            assertThatThrownBy { CompanyPositionName.custom(invalidName) }
                .isInstanceOfSatisfying(MateException::class.java) { exception ->
                    assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
    }
}
