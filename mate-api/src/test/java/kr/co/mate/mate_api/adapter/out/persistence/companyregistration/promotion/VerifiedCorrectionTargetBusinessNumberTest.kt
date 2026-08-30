package kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion

import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.LockedSignupProfileRun
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.LockedSignupProfileStep
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentPolicy
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

class VerifiedCorrectionTargetBusinessNumberTest {
    @Test
    fun `잠긴 업로더 작업의 저장 번호가 확인 번호와 같을 때만 exact run을 반환한다`() {
        val run = readyRun(TARGET_NUMBER)
        val locked = LockedCompanyRegistrationProfilePromotion(run, emptyList())
        val target = VerifiedCorrectionTargetBusinessNumber.fromLockedRegistrationEvidence(TARGET_NUMBER)

        assertThat(locked.requireExactTargetRun(target)).isSameAs(run)
    }

    @Test
    fun `다른 번호의 완료 작업을 정정 대상 자료로 섞지 않는다`() {
        val locked = LockedCompanyRegistrationProfilePromotion(readyRun(OLD_NUMBER), emptyList())
        val target = VerifiedCorrectionTargetBusinessNumber.fromLockedRegistrationEvidence(TARGET_NUMBER)

        val error = assertThrows<MateException> { locked.requireExactTargetRun(target) }

        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    private fun readyRun(businessNumber: BusinessNumber): LockedSignupProfileRun =
        LockedSignupProfileRun(
            id = UUID.randomUUID(),
            connectionId = UUID.randomUUID(),
            businessNumber = businessNumber,
            requestedByAccountId = 1L,
            status = CompanyProfileEnrichmentRunStatus.COMPLETED,
            totalSteps = CompanyProfileEnrichmentPolicy.TOTAL_STEPS,
            completedSteps = CompanyProfileEnrichmentPolicy.TOTAL_STEPS,
            steps =
                CompanyProfileEnrichmentPolicy.STEP_ORDER.map { type ->
                    LockedSignupProfileStep(
                        id = UUID.randomUUID(),
                        type = type,
                        status = CompanyProfileEnrichmentStepStatus.NO_DATA,
                        reportSnapshotId = null,
                    )
                },
        )

    private companion object {
        val TARGET_NUMBER = BusinessNumber("1208101574")
        val OLD_NUMBER = BusinessNumber("2208162517")
    }
}
