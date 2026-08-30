package kr.co.mate.mate_api.domain.companyregistration

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber

/** 현재 미인증 회사의 사업자번호를 증명서에서 확인한 번호로 바로잡겠다는 사용자 선택이다. */
enum class CompanyRegistrationBusinessNumberCorrectionChoice {
    CORRECT_CURRENT_UNVERIFIED,
}

/** 현재 회사와 증명서 번호가 다를 때 번호 정정 확인을 제공할 수 있는지 나타낸다. */
sealed interface CompanyRegistrationBusinessNumberCorrectionDecision {
    data object NotRequired : CompanyRegistrationBusinessNumberCorrectionDecision

    data object ConfirmationRequired : CompanyRegistrationBusinessNumberCorrectionDecision

    data object CurrentCompanyNotUnverified : CompanyRegistrationBusinessNumberCorrectionDecision

    data object PermissionDenied : CompanyRegistrationBusinessNumberCorrectionDecision

    data object TargetBusinessNumberOccupied : CompanyRegistrationBusinessNumberCorrectionDecision
}

/** 현재 회사 상태와 대상 번호 점유 여부를 조합해 번호 정정 확인을 보여줄 수 있는지 결정한다. */
class CompanyRegistrationBusinessNumberCorrectionPolicy {
    /** 같은 번호는 기존 등록 경로를 유지하고, 비어 있는 다른 번호에만 명시적 정정 선택을 요구한다. */
    fun resolve(
        currentBusinessNumber: BusinessNumber,
        certificateBusinessNumber: BusinessNumber,
        currentVerificationStatus: CompanyVerificationStatus,
        canManageVerification: Boolean,
        targetBusinessNumberOccupied: Boolean,
    ): CompanyRegistrationBusinessNumberCorrectionDecision {
        if (currentVerificationStatus != CompanyVerificationStatus.UNVERIFIED) {
            return CompanyRegistrationBusinessNumberCorrectionDecision.CurrentCompanyNotUnverified
        }
        if (currentBusinessNumber == certificateBusinessNumber) {
            return CompanyRegistrationBusinessNumberCorrectionDecision.NotRequired
        }
        if (targetBusinessNumberOccupied) {
            return CompanyRegistrationBusinessNumberCorrectionDecision.TargetBusinessNumberOccupied
        }
        if (!canManageVerification) {
            return CompanyRegistrationBusinessNumberCorrectionDecision.PermissionDenied
        }
        return CompanyRegistrationBusinessNumberCorrectionDecision.ConfirmationRequired
    }
}
