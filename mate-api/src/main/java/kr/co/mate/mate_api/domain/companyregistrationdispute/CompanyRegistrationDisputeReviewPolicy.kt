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
    /**
     * 이의제기 접수 또는 개시된 검토의 기존 처리 기한 도달을 운영 심사 대상으로 판단한다.
     * 제안 응답 대기는 검토가 아니므로 최초 기한이 지나도 지연으로 보지 않는다.
     *
     * @param type 서로 다른 회사의 사건만 운영 심사 대상으로 판단한다.
     * @param status 저장된 현재 사건 상태
     * @param reviewOpenedAt 실제 신청·수락·자동·운영 개시 시각, null이면 검토가 열리지 않았다.
     * @param decisionDueAt 기존 회사 검토의 운영 처리 마감, null이면 지연을 판단하지 않는다.
     * @param appealSubmittedAt 실제 이의제기 접수 시각, null이면 접수 사실이 없다.
     * @param asOf 조회 또는 판정 기준 시각이며 처리 마감 정각부터 지연이다.
     * @return 처리 사유와 대기 시작 시각, 현재 심사가 필요하지 않으면 null
     */
    fun actionRequired(
        type: CompanyMergeCaseType,
        status: CompanyMergeCaseStatus,
        reviewOpenedAt: OffsetDateTime?,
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
                reviewOpenedAt != null &&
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
