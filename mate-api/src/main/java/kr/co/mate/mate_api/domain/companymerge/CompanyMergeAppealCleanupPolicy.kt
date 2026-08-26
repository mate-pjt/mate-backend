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

    fun canSubmitInquiry(
        caseType: CompanyMergeCaseType,
        status: CompanyMergeCaseStatus,
        reviewRequested: Boolean,
        decisionDueAt: OffsetDateTime?,
        appealDueAt: OffsetDateTime?,
        now: OffsetDateTime,
    ): Boolean {
        if (caseType != CompanyMergeCaseType.CROSS_COMPANY) return false
        return when (status) {
            CompanyMergeCaseStatus.REVIEW_PENDING ->
                reviewRequested || (decisionDueAt != null && now.isBefore(decisionDueAt))
            CompanyMergeCaseStatus.REJECTED ->
                appealDueAt != null && now.isBefore(appealDueAt)
            CompanyMergeCaseStatus.APPEAL_SUBMITTED -> true
            else -> false
        }
    }
}

/** 신청하지 않았거나 거절 후 이의제기하지 않은 회사의 보호 기한 만료를 판단한다. */
class CompanyMergeCleanupEligibilityPolicy {
    fun isDue(
        caseType: CompanyMergeCaseType,
        status: CompanyMergeCaseStatus,
        reviewRequested: Boolean,
        decisionDueAt: OffsetDateTime?,
        appealDueAt: OffsetDateTime?,
        now: OffsetDateTime,
    ): Boolean {
        if (caseType != CompanyMergeCaseType.CROSS_COMPANY) return false
        return when (status) {
            CompanyMergeCaseStatus.REVIEW_PENDING ->
                !reviewRequested && decisionDueAt != null && !now.isBefore(decisionDueAt)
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
