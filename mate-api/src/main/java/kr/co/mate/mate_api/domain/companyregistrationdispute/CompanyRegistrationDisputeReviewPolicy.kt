package kr.co.mate.mate_api.domain.companyregistrationdispute

import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import java.time.OffsetDateTime

/** 운영 심사가 필요한 현재 사건의 원인을 구분한다. */
enum class CompanyRegistrationDisputeReviewReason {
    APPEAL_SUBMITTED,
    VERIFIED_COMPANY_RESPONSE_OVERDUE,
}

/** 운영자가 회사 인증 충돌에 내릴 수 있는 세 판정이다. */
enum class CompanyRegistrationDisputeDecision {
    KEEP_VERIFIED_COMPANY,
    REQUIRE_COMPANY_REVIEW,
    CANCEL_VERIFICATION_AND_RESTORE_SOURCE,
}

/** 기존 merge case 사실만으로 현재 운영자가 처리할 사유와 대기 시작 시각을 판단한다. */
class CompanyRegistrationDisputeReviewPolicy {
    /** 이의제기 접수 또는 요청된 검토의 기한 도달 시에만 처리 필요 결과를 반환한다. */
    fun actionRequired(
        type: CompanyMergeCaseType,
        status: CompanyMergeCaseStatus,
        reviewRequestedAt: OffsetDateTime?,
        decisionDueAt: OffsetDateTime?,
        appealSubmittedAt: OffsetDateTime?,
        asOf: OffsetDateTime,
    ): CompanyRegistrationDisputeReviewRequirement? {
        if (type != CompanyMergeCaseType.CROSS_COMPANY) return null
        return when {
            status == CompanyMergeCaseStatus.APPEAL_SUBMITTED && appealSubmittedAt != null ->
                CompanyRegistrationDisputeReviewRequirement(
                    CompanyRegistrationDisputeReviewReason.APPEAL_SUBMITTED,
                    appealSubmittedAt,
                )
            status == CompanyMergeCaseStatus.REVIEW_PENDING &&
                reviewRequestedAt != null &&
                decisionDueAt != null &&
                !asOf.isBefore(decisionDueAt) ->
                CompanyRegistrationDisputeReviewRequirement(
                    CompanyRegistrationDisputeReviewReason.VERIFIED_COMPANY_RESPONSE_OVERDUE,
                    decisionDueAt,
                )
            else -> null
        }
    }
}

/** 처리 사유와 오래된 사건 정렬에 사용할 기준 시각을 함께 반환한다. */
data class CompanyRegistrationDisputeReviewRequirement(
    val reason: CompanyRegistrationDisputeReviewReason,
    val actionRequiredAt: OffsetDateTime,
)
