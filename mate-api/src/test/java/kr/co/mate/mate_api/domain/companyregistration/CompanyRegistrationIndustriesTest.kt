package kr.co.mate.mate_api.domain.companyregistration

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class CompanyRegistrationIndustriesTest {
    @Test
    fun `번호 등록은 두 값을 함께 생략하거나 한 개 이상의 보유 업종과 주력을 지정한다`() {
        assertThat(CompanyRegistrationIndustries.of(null, null)).isNull()
        val codes = (1..100).map { it.toString() }
        val selected = requireNotNull(CompanyRegistrationIndustries.of(" 1 ", codes))
        assertThat(selected.primaryCode).isEqualTo("1")
        assertThat(selected.codes).hasSize(100)
    }

    @Test
    fun `빈 목록과 주력 누락 및 코드 오류는 등록 전에 거절한다`() {
        val invalid =
            listOf(
                null to listOf("1"),
                "1" to null,
                "1" to emptyList(),
                "1" to listOf("2"),
                "1" to listOf("1", " 1"),
                "1" to listOf("1", " "),
                "1" to listOf("1", null),
                "1" to listOf("1", "X".repeat(21)),
                "1" to (1..101).map { it.toString() },
            )
        invalid.forEach { (primary, codes) ->
            val error = assertThrows<MateException> { CompanyRegistrationIndustries.of(primary, codes) }
            assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
    }
}
