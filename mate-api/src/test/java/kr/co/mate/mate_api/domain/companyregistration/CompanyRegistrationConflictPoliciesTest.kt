package kr.co.mate.mate_api.domain.companyregistration

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CompanyRegistrationConflictPoliciesTest {
    private val choicePolicy = CompanyRegistrationConflictChoicePolicy()
    private val resolutionPolicy = CompanyRegistrationConflictResolutionPolicy()
    private val businessNumberCorrectionPolicy = CompanyRegistrationBusinessNumberCorrectionPolicy()

    @Test
    fun `외부 인증자는 기존 회사 재사용과 새 인증 회사 생성을 모두 선택할 수 있다`() {
        val conflict = choicePolicy.resolve(EXISTING_COMPANY_ID, "기존 회사", null, false)

        assertThat(conflict.allowedChoices).containsExactlyInAnyOrderElementsOf(CompanyRegistrationConflictChoice.entries)
    }

    @Test
    fun `기존 회사의 문서 관리자는 재사용만 가능하고 다른 소속 사용자는 선택할 수 없다`() {
        val existingMember = choicePolicy.resolve(EXISTING_COMPANY_ID, "기존 회사", EXISTING_COMPANY_ID, true)
        val otherMember = choicePolicy.resolve(EXISTING_COMPANY_ID, "기존 회사", EXISTING_COMPANY_ID + 1, true)

        assertThat(existingMember.allowedChoices).containsExactly(CompanyRegistrationConflictChoice.REUSE_EXISTING)
        assertThat(otherMember.allowedChoices).isEmpty()
    }

    @Test
    fun `충돌 선택 누락과 기존 구성원의 새 회사 선택을 명시적인 실패로 결정한다`() {
        val missing = resolutionPolicy.resolve(EXISTING_COMPANY_ID, null, null)
        val memberCreatesNew =
            resolutionPolicy.resolve(
                EXISTING_COMPANY_ID,
                EXISTING_COMPANY_ID,
                CompanyRegistrationConflictChoice.CREATE_NEW_VERIFIED,
            )

        assertThat(missing).isEqualTo(
            CompanyRegistrationConflictResolution.Failure(CompanyRegistrationConflictResolutionFailure.CHOICE_REQUIRED),
        )
        assertThat(memberCreatesNew).isEqualTo(
            CompanyRegistrationConflictResolution.Failure(CompanyRegistrationConflictResolutionFailure.CHOICE_NOT_ALLOWED),
        )
    }

    @Test
    fun `외부 인증자의 두 선택은 source 회사가 명시된 서로 다른 등록 경로가 된다`() {
        assertThat(
            resolutionPolicy.resolve(
                EXISTING_COMPANY_ID,
                null,
                CompanyRegistrationConflictChoice.REUSE_EXISTING,
            ),
        ).isEqualTo(CompanyRegistrationConflictResolution.CreateVerified(EXISTING_COMPANY_ID, proposeMerge = true))
        assertThat(
            resolutionPolicy.resolve(
                EXISTING_COMPANY_ID,
                null,
                CompanyRegistrationConflictChoice.CREATE_NEW_VERIFIED,
            ),
        ).isEqualTo(CompanyRegistrationConflictResolution.CreateVerified(EXISTING_COMPANY_ID))
    }

    @Test
    fun `현재 회사가 인증을 마쳤으면 번호 일치와 대상 번호 점유보다 먼저 추가 등록을 차단한다`() {
        val sameBusinessNumber = BusinessNumber("1234567891")

        assertThat(
            businessNumberCorrectionPolicy.resolve(
                currentBusinessNumber = sameBusinessNumber,
                certificateBusinessNumber = sameBusinessNumber,
                currentVerificationStatus = CompanyVerificationStatus.VERIFIED,
                canManageVerification = true,
                targetBusinessNumberOccupied = false,
            ),
        ).isEqualTo(CompanyRegistrationBusinessNumberCorrectionDecision.CurrentCompanyNotUnverified)
        assertThat(
            businessNumberCorrectionPolicy.resolve(
                currentBusinessNumber = BusinessNumber("0987654321"),
                certificateBusinessNumber = sameBusinessNumber,
                currentVerificationStatus = CompanyVerificationStatus.VERIFIED,
                canManageVerification = true,
                targetBusinessNumberOccupied = true,
            ),
        ).isEqualTo(CompanyRegistrationBusinessNumberCorrectionDecision.CurrentCompanyNotUnverified)
    }

    private companion object {
        const val EXISTING_COMPANY_ID = 41L
    }
}
