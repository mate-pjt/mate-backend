package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConfirmedProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPrimaryIndustryCode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalId
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalRevision
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.UUID

class CompanyOnboardingRequestDigesterTest {
    private val digester = CompanyOnboardingRequestDigester()

    @Test
    fun `등록 digest는 trim과 blank optional을 같은 canonical payload로 처리한다`() {
        val first = digest(CompanyRegistrationConfirmedProfile(" 회사 ", " 주소 ", " ", null))
        val second = digest(CompanyRegistrationConfirmedProfile("회사", "주소", null, "  "))

        assertThat(first).isEqualTo(second)
    }

    @Test
    fun `등록 digest는 proposal identity와 확인 profile 및 업종 code 변화에 모두 민감하다`() {
        val baseline = digest(PROFILE)

        assertThat(digest(PROFILE, proposalId = UUID.randomUUID())).isNotEqualTo(baseline)
        assertThat(digest(PROFILE, revision = 2)).isNotEqualTo(baseline)
        assertThat(digest(CompanyRegistrationConfirmedProfile("다른 회사", "주소", null, null))).isNotEqualTo(baseline)
        assertThat(digest(PROFILE, industryCode = "1440")).isNotEqualTo(baseline)
    }

    @Test
    fun `선호가 없는 등록 digest는 기존 v1 canonical 결과를 그대로 유지한다`() {
        assertThat(digest(PROFILE))
            .isEqualTo("504fcb5b34b722f25a2ebb46fcef2950af5600c4fd637fdd54ed00e6560eb544")
    }

    @Test
    fun `선호가 있는 등록 digest만 v2에서 enum 변경을 구분한다`() {
        val withoutPreference = digest(PROFILE)
        val any = digest(PROFILE, preference = PreferredBidNoticeAmountRange.ANY)
        val specific =
            digest(
                PROFILE,
                preference = PreferredBidNoticeAmountRange.FROM_100_MILLION_TO_500_MILLION,
            )

        assertThat(any).isNotEqualTo(withoutPreference)
        assertThat(specific).isNotEqualTo(withoutPreference)
        assertThat(specific).isNotEqualTo(any)
    }

    private fun digest(
        profile: CompanyRegistrationConfirmedProfile,
        proposalId: UUID = PROPOSAL_ID,
        revision: Int = 1,
        industryCode: String = "4991",
        preference: PreferredBidNoticeAmountRange? = null,
    ): String =
        digester
            .digestRegistration(
                CompanyRegistrationProposalId(proposalId),
                CompanyRegistrationProposalRevision(revision),
                DOCUMENT_ID,
                VERSION_ID,
                profile,
                CompanyRegistrationPrimaryIndustryCode.of(industryCode),
                preference,
            ).value

    private companion object {
        val PROPOSAL_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000064")
        val DOCUMENT_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000064")
        val VERSION_ID: UUID = UUID.fromString("30000000-0000-0000-0000-000000000064")
        val PROFILE = CompanyRegistrationConfirmedProfile("회사", "주소", null, null)
    }
}
