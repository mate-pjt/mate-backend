package kr.co.mate.mate_api.domain.companyregistration

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class CompanyRegistrationProposalTest {
    @Test
    fun `나라장터 primary가 있으면 같은 industry code만 echo할 수 있다`() {
        val requirement = CompanyRegistrationPrimaryIndustryRequirement.fromProposedIndustryCode("4991")
        val requested = CompanyRegistrationPrimaryIndustryCode.of(" 4991 ")

        assertThat(requirement.select(requested))
            .isEqualTo(
                CompanyRegistrationPrimaryIndustrySelection(
                    industryCode = CompanyRegistrationPrimaryIndustryCode.of("4991"),
                    source = CompanyRegistrationPrimaryIndustrySource.NARA_ECHO,
                ),
            )
        assertThatThrownBy { requirement.select(CompanyRegistrationPrimaryIndustryCode.of("1440")) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `나라장터 primary가 없을 때만 사용자 업종 선택으로 기록한다`() {
        val requirement = CompanyRegistrationPrimaryIndustryRequirement.fromProposedIndustryCode(null)

        assertThat(requirement.select(CompanyRegistrationPrimaryIndustryCode.of("1440")))
            .isEqualTo(
                CompanyRegistrationPrimaryIndustrySelection(
                    industryCode = CompanyRegistrationPrimaryIndustryCode.of("1440"),
                    source = CompanyRegistrationPrimaryIndustrySource.USER_SELECTED,
                ),
            )
    }

    @Test
    fun `회사 확인값은 trim하지만 저장 한도를 넘는 값을 자르지 않고 거부한다`() {
        val profile = CompanyRegistrationConfirmedProfile("  메이트  ", null, null, null)

        assertThat(profile.companyName).isEqualTo("메이트")
        assertThatThrownBy {
            CompanyRegistrationConfirmedProfile("가".repeat(201), null, null, null)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `업종 code는 trim하고 저장 한도와 빈 값을 거부하며 진단 문자열을 가린다`() {
        val code = CompanyRegistrationPrimaryIndustryCode.of(" 4991 ")

        assertThat(code.value).isEqualTo("4991")
        assertThat(code.toString()).doesNotContain("4991")
        assertThatThrownBy { CompanyRegistrationPrimaryIndustryCode.of(" ") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { CompanyRegistrationPrimaryIndustryCode.of("1".repeat(21)) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
