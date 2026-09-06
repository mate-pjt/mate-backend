package kr.co.mate.mate_api.domain.companymerge

import java.time.Duration
import java.time.OffsetDateTime

enum class CompanyMergeContactType {
    APPEAL,
    INQUIRY,
}

/** 보호 중 문의와 거절 후 이의제기의 서로 다른 허용 시점을 판단한다. */
class CompanyMergeContactPolicy {
    fun canSubmitAppeal(
        caseType: CompanyMergeCaseType,
        status: CompanyMergeCaseStatus,
        appealDueAt: OffsetDateTime?,
        now: OffsetDateTime,
    ): Boolean =
        caseType == CompanyMergeCaseType.CROSS_COMPANY &&
            status == CompanyMergeCaseStatus.REJECTED &&
            appealDueAt != null &&
            now.isBefore(appealDueAt)

    /**
     * 진행 중 검토 또는 아직 보호 중인 원본 회사의 문의를 허용한다.
     * @param caseType 서로 다른 회사의 사건만 문의할 수 있다.
     * @param status 현재 사건 상태
     * @param reviewOpened 실제 신청 또는 별도 개시로 검토가 열렸으면 true
     * @param decisionDueAt 제안 응답 기한이 있으면 그 기한, 없으면 최초 신청 보호 기한
     * @param appealDueAt 거절 후 이의제기 보호 기한
     * @param now 보호 기한 미만인지 판단할 Clock 시각
     * @return 문의가 허용되면 true, 종료되었거나 보호 기한이 없거나 만료되면 false
     */
    fun canSubmitInquiry(
        caseType: CompanyMergeCaseType,
        status: CompanyMergeCaseStatus,
        reviewOpened: Boolean,
        decisionDueAt: OffsetDateTime?,
        appealDueAt: OffsetDateTime?,
        now: OffsetDateTime,
    ): Boolean {
        if (caseType != CompanyMergeCaseType.CROSS_COMPANY) return false
        return when (status) {
            CompanyMergeCaseStatus.REVIEW_PENDING ->
                reviewOpened || (decisionDueAt != null && now.isBefore(decisionDueAt))
            CompanyMergeCaseStatus.REJECTED ->
                appealDueAt != null && now.isBefore(appealDueAt)
            CompanyMergeCaseStatus.APPEAL_SUBMITTED -> true
            else -> false
        }
    }
}

/** 신청하지 않았거나 거절 후 이의제기하지 않은 회사의 보호 기한 만료를 판단한다. */
class CompanyMergeCleanupEligibilityPolicy {
    /**
     * 제안 없는 미신청 사건의 최초 보호 만료 또는 거절 후 미이의 만료만 삭제 대상으로 판단한다.
     * 제안은 응답 기한에 검토를 열어야 하므로 최초 보호 기한이 지나도 삭제 대상이 아니다.
     *
     * @param caseType 서로 다른 회사를 합치는 사건만 정리 대상이다.
     * @param status 현재 사건의 상태
     * @param reviewOpened 실제 신청 또는 별도 검토 개시가 있으면 true
     * @param decisionDueAt 제안 없는 원본 회사의 최초 신청 보호 마감, null이면 만료하지 않는다.
     * @param appealDueAt 거절 후 이의제기 마감, null이면 만료하지 않는다.
     * @param now 만료를 평가하는 Clock 시각이며 마감 정각부터 만료다.
     * @param hasProposal 최초 제안 사실이 있으면 true이며 미신청 정리를 차단한다.
     * @return 보호가 끝나 정리를 시작할 수 있으면 true, 진행 중 또는 이의제기 접수 상태면 false
     */
    fun isDue(
        caseType: CompanyMergeCaseType,
        status: CompanyMergeCaseStatus,
        reviewOpened: Boolean,
        decisionDueAt: OffsetDateTime?,
        appealDueAt: OffsetDateTime?,
        now: OffsetDateTime,
        hasProposal: Boolean = false,
    ): Boolean {
        if (caseType != CompanyMergeCaseType.CROSS_COMPANY) return false
        return when (status) {
            CompanyMergeCaseStatus.REVIEW_PENDING ->
                !reviewOpened && !hasProposal && decisionDueAt != null && !now.isBefore(decisionDueAt)
            CompanyMergeCaseStatus.REJECTED ->
                appealDueAt != null && !now.isBefore(appealDueAt)
            else -> false
        }
    }
}

/** 회사 정리 작업이 멈췄을 때 짧게 기다린 뒤 다시 시도할 시각을 계산한다. */
class CompanyMergeCleanupRetryPolicy(
    private val delays: List<Duration> =
        listOf(
            Duration.ofMinutes(1),
            Duration.ofMinutes(5),
            Duration.ofMinutes(15),
            Duration.ofHours(1),
        ),
) {
    init {
        require(delays.isNotEmpty() && delays.all { !it.isZero && !it.isNegative })
    }

    fun nextAttemptAt(
        attemptCount: Int,
        failedAt: OffsetDateTime,
    ): OffsetDateTime {
        require(attemptCount >= 1)
        return failedAt.plus(delays[(attemptCount - 1).coerceAtMost(delays.lastIndex)])
    }
}
