package kr.co.mate.mate_api.domain.companyregistration

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CompanyRegistrationConflictPoliciesTest {
    private val choicePolicy = CompanyRegistrationConflictChoicePolicy()
    private val resolutionPolicy = CompanyRegistrationConflictResolutionPolicy()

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
        ).isEqualTo(CompanyRegistrationConflictResolution.ReuseAsExternal(EXISTING_COMPANY_ID))
        assertThat(
            resolutionPolicy.resolve(
                EXISTING_COMPANY_ID,
                null,
                CompanyRegistrationConflictChoice.CREATE_NEW_VERIFIED,
            ),
        ).isEqualTo(CompanyRegistrationConflictResolution.CreateVerified(EXISTING_COMPANY_ID))
    }

    private companion object {
        const val EXISTING_COMPANY_ID = 41L
    }
}
