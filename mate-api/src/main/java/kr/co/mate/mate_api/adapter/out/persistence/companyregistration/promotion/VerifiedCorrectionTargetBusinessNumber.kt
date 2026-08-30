package kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion

import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.LockedSignupProfileRun
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 같은 거래에서 잠근 증명서와 등록 제안이 확인한 번호 정정 대상이다. */
@JvmInline
value class VerifiedCorrectionTargetBusinessNumber private constructor(
    val businessNumber: BusinessNumber,
) {
    companion object {
        /** 잠근 증명서와 등록 제안의 번호 확인이 끝난 뒤에만 정정 대상 번호를 만든다. */
        fun fromLockedRegistrationEvidence(businessNumber: BusinessNumber): VerifiedCorrectionTargetBusinessNumber =
            VerifiedCorrectionTargetBusinessNumber(businessNumber)
    }
}

/** 잠근 업로더의 완료된 가입 수집 작업이 확인된 정정 대상 번호와 같은지 검증한다. */
fun LockedCompanyRegistrationProfilePromotion.requireExactTargetRun(
    target: VerifiedCorrectionTargetBusinessNumber,
): LockedSignupProfileRun {
    val run = uploaderRun
    if (!run.readyForRegistration || run.businessNumber != target.businessNumber) {
        throw MateException(
            GlobalErrorCode.INTERNAL_SERVER_ERROR,
            "정정 대상 번호와 가입 공개정보 수집 작업이 일치하지 않습니다.",
        )
    }
    return run
}
