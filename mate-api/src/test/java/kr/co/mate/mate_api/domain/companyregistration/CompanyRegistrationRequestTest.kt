package kr.co.mate.mate_api.domain.companyregistration

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class CompanyRegistrationRequestTest {
    @Test
    fun `회사 확인 profile은 필수값을 trim하고 blank optional 값을 null로 만든다`() {
        val profile =
            CompanyRegistrationConfirmedProfile(
                companyName = "  메이트  ",
                baseAddress = "  대전광역시  ",
                detailAddress = "   ",
                telephoneNumber = null,
            )

        assertThat(profile.companyName).isEqualTo("메이트")
        assertThat(profile.baseAddress).isEqualTo("대전광역시")
        assertThat(profile.detailAddress).isNull()
        assertThat(profile.telephoneNumber).isNull()
        assertThat(profile.toString()).doesNotContain("메이트", "대전광역시")
    }

    @Test
    fun `회사 확인 profile은 각 DB 저장 길이 경계를 넘으면 거부한다`() {
        assertThatThrownBy { CompanyRegistrationConfirmedProfile("가".repeat(201), null, null, null) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { CompanyRegistrationConfirmedProfile("회사", "가".repeat(501), null, null) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { CompanyRegistrationConfirmedProfile("회사", null, "가".repeat(501), null) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { CompanyRegistrationConfirmedProfile("회사", null, null, "1".repeat(31)) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
