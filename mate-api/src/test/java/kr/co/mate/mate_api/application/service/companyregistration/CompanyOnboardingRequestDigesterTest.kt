package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType.SOCIAL_ENTERPRISE
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType.WOMEN_OWNED
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationBusinessNumberCorrectionChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationIndustries
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationManualCapability
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationManualProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPrimaryIndustryCode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalId
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalRevision
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.UUID

class CompanyOnboardingRequestDigesterTest {
    private val digester = CompanyOnboardingRequestDigester()

    @Test
    fun `등록 digest는 정규화된 null 전화번호를 같은 canonical payload로 처리한다`() {
        val first = digest(null)
        val second = digest(null)

        assertThat(first).isEqualTo(second)
    }

    @Test
    fun `등록 digest는 proposal identity와 전화번호 및 업종 code 변화에 모두 민감하다`() {
        val baseline = digest(null)

        assertThat(digest(null, proposalId = UUID.randomUUID())).isNotEqualTo(baseline)
        assertThat(digest(null, revision = 2)).isNotEqualTo(baseline)
        assertThat(digest("02-0000-0000")).isNotEqualTo(baseline)
        assertThat(digest(null, industryCode = "1440")).isNotEqualTo(baseline)
    }

    @Test
    fun `대표자 선택과 custom 직급은 서로 다른 등록 요청으로 구분한다`() {
        assertThat(digest(null, representative = true))
            .isNotEqualTo(digest(null, representative = false, positionName = "사원"))
    }

    @Test
    fun `충돌 선택은 기존 무선택 요청과 두 등록 방식을 서로 다른 digest로 구분한다`() {
        val withoutChoice = digest(null)
        val reuse = digest(null, conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING)
        val create = digest(null, conflictChoice = CompanyRegistrationConflictChoice.CREATE_NEW_VERIFIED)

        assertThat(reuse).isNotEqualTo(withoutChoice)
        assertThat(create).isNotEqualTo(withoutChoice)
        assertThat(create).isNotEqualTo(reuse)
    }

    @Test
    fun `번호 정정 선택을 생략하면 기존 등록 요청과 완전히 같은 값을 만든다`() {
        assertThat(digest(null))
            .isEqualTo("fb9bbfce42f5beb32414f8667ab2793cfe486543be58c2f1c68decaf808ecda3")
    }

    @Test
    fun `번호 정정을 선택한 요청은 기존 요청과 다른 값으로 구분한다`() {
        assertThat(
            digest(
                null,
                correctionChoice =
                    CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
            ),
        ).isNotEqualTo(digest(null))
    }

    @Test
    fun `선호가 있는 등록 digest만 v2에서 enum 변경을 구분한다`() {
        val withoutPreference = digest(null)
        val any = digest(null, preference = PreferredBidNoticeAmountRange.ANY)
        val specific =
            digest(
                null,
                preference = PreferredBidNoticeAmountRange.FROM_100_MILLION_TO_500_MILLION,
            )

        assertThat(any).isNotEqualTo(withoutPreference)
        assertThat(specific).isNotEqualTo(withoutPreference)
        assertThat(specific).isNotEqualTo(any)
    }

    @Test
    fun `수기 값이 있는 등록 요청만 digest가 달라지고 금액 표기와 인증 순서는 같은 값으로 본다`() {
        val manual = manualProfile(BigDecimal("1500000000"), linkedMapOf(SOCIAL_ENTERPRISE to null, WOMEN_OWNED to true))
        val sameValue = manualProfile(BigDecimal("1.5E9"), linkedMapOf(WOMEN_OWNED to true, SOCIAL_ENTERPRISE to null))

        assertThat(digest(null, manualProfile = null)).isEqualTo(digest(null))
        assertThat(digest(null, manualProfile = manual)).isNotEqualTo(digest(null))
        assertThat(digest(null, manualProfile = manual)).isEqualTo(digest(null, manualProfile = sameValue))
        assertThat(digest(null, manualProfile = manual))
            .isNotEqualTo(digest(null, manualProfile = manualProfile(BigDecimal("1500000001"), mapOf(WOMEN_OWNED to true))))
    }

    @Test
    fun `미인증 등록 digest도 수기 값이 없으면 기존 값과 같고 수기 값이 다르면 구분한다`() {
        val selection = CompanyRegistrationPositionSelection(true, CompanyPositionName.representative())
        val baseline = digester.digestUnverifiedRegistration(PROPOSAL_ID, null, selection)

        assertThat(digester.digestUnverifiedRegistration(PROPOSAL_ID, null, selection, null)).isEqualTo(baseline)
        assertThat(
            digester.digestUnverifiedRegistration(PROPOSAL_ID, null, selection, manualProfile(BigDecimal.ONE, emptyMap())),
        ).isNotEqualTo(baseline)
        assertThat(
            digester.digestUnverifiedRegistration(PROPOSAL_ID, null, selection, manualProfile(null, mapOf(WOMEN_OWNED to false))),
        ).isNotEqualTo(digester.digestUnverifiedRegistration(PROPOSAL_ID, null, selection, manualProfile(null, mapOf(WOMEN_OWNED to null))))
    }

    @Test
    fun `금액 없는 대표 면허 보유와 미보유를 구분하고 미응답은 이전 요청 형식을 유지한다`() {
        val baseline = manualProfile(null, emptyMap())
        assertThat(baseline.digestValues()).containsExactly("manual-profile:v1", null)
        val answers = listOf(null, false, true).map { baseline.copy(representativeLicense = it) }
        assertThat(answers.map { digest(null, manualProfile = it) }).doesNotHaveDuplicates()
    }

    @Test
    fun `업종 순서와 공백은 무시하고 실제 선택을 바꾸면 등록 요청을 구분한다`() {
        val initial = digest(null, industries = CompanyRegistrationIndustries.of("4991", listOf("4991", "4992")))
        assertThat(digest(null, industries = CompanyRegistrationIndustries.of(" 4991 ", listOf(" 4992", "4991")))).isEqualTo(initial)
        assertThat(digest(null, industries = CompanyRegistrationIndustries.of("4991", listOf("4991")))).isNotEqualTo(initial)
        assertThat(digest(null)).isNotEqualTo(initial)
    }

    private fun manualProfile(
        amountKrw: BigDecimal?,
        certifications: Map<ProcurementCompanyCertificationType, Boolean?>,
    ): CompanyRegistrationManualProfile =
        CompanyRegistrationManualProfile(
            amountKrw?.let { CompanyRegistrationManualCapability(7L, "금속창호공사업", it, 2025, true) },
            certifications,
        )

    private fun digest(
        telephoneNumber: String?,
        proposalId: UUID = PROPOSAL_ID,
        revision: Int = 1,
        industryCode: String = "4991",
        preference: PreferredBidNoticeAmountRange? = null,
        representative: Boolean = true,
        positionName: String? = null,
        conflictChoice: CompanyRegistrationConflictChoice? = null,
        correctionChoice: CompanyRegistrationBusinessNumberCorrectionChoice? = null,
        manualProfile: CompanyRegistrationManualProfile? = null,
        industries: CompanyRegistrationIndustries? = null,
    ): String =
        digester
            .digestRegistration(
                CompanyRegistrationProposalId(proposalId),
                CompanyRegistrationProposalRevision(revision),
                DOCUMENT_ID,
                VERSION_ID,
                telephoneNumber,
                CompanyRegistrationPrimaryIndustryCode.of(industryCode),
                preference,
                CompanyRegistrationPositionSelection(
                    representative,
                    if (representative) CompanyPositionName.representative() else CompanyPositionName.custom(requireNotNull(positionName)),
                ),
                conflictChoice,
                correctionChoice,
                manualProfile,
                industries,
            ).value

    private companion object {
        val PROPOSAL_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000064")
        val DOCUMENT_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000064")
        val VERSION_ID: UUID = UUID.fromString("30000000-0000-0000-0000-000000000064")
    }
}
