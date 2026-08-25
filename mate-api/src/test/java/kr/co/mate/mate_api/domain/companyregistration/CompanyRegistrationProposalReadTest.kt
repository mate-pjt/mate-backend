package kr.co.mate.mate_api.domain.companyregistration

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class CompanyRegistrationProposalReadTest {
    @Test
    fun `identity는 yyyyMMdd만 허용하고 진단 문자열에서 값을 숨긴다`() {
        val identity = CompanyRegistrationProposalIdentity(BusinessNumber("1234567891"), "테스트대표", "20200101")

        assertThat(identity.toString()).doesNotContain("1234567891", "테스트대표", "20200101")
        assertThatThrownBy {
            CompanyRegistrationProposalIdentity(BusinessNumber("1234567891"), "테스트대표", "2020-01-01")
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `profile과 주력 업종 진단 문자열은 회사 식별 정보를 숨긴다`() {
        val profile = CompanyRegistrationProposalProfile("메이트", "서울특별시", null, "02-0000-0000")
        val industry = CompanyRegistrationProposalPrimaryIndustry("4991", "금속창호공사업")

        assertThat(profile.toString()).doesNotContain("메이트", "서울특별시", "02-0000-0000")
        assertThat(industry.toString()).doesNotContain("4991", "금속창호공사업")
        assertThat(CompanyVerificationStatus.entries).containsExactly(
            CompanyVerificationStatus.LEGACY,
            CompanyVerificationStatus.UNVERIFIED,
            CompanyVerificationStatus.VERIFIED,
        )
    }
}
