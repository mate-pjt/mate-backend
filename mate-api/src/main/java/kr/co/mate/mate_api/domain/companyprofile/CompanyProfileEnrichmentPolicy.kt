package kr.co.mate.mate_api.domain.companyprofile

import java.time.Duration
import java.time.OffsetDateTime

/** 기본 회사 프로필 보강 run의 step 구성, 재시도, 진행률 계산 정책이다. */
object CompanyProfileEnrichmentPolicy {
    const val TOTAL_STEPS: Int = 3
    const val MAX_ATTEMPTS: Int = 4

    /** 사용자 polling과 worker 전반에서 공유하는 고정 source 표시 순서다. */
    val STEP_ORDER: List<CompanyProfileEnrichmentStepType> =
        listOf(
            CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES,
            CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT,
            CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE,
        )

    private val retryDelays = listOf(Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(15))

    /** 완료된 시도 번호에 대응하는 다음 실행 시각이며 네 번째 시도에는 값이 없다. */
    fun nextAttemptAt(
        completedAttempt: Int,
        failedAt: OffsetDateTime,
    ): OffsetDateTime? {
        require(completedAttempt in 1..MAX_ATTEMPTS) {
            "Profile enrichment attempt must be between 1 and $MAX_ATTEMPTS"
        }
        return retryDelays.getOrNull(completedAttempt - 1)?.let(failedAt::plus)
    }

    /** 세 step 상태 중 terminal 상태만 완료 진행률로 집계한다. */
    fun completedSteps(statuses: Collection<CompanyProfileEnrichmentStepStatus>): Int {
        require(statuses.size == TOTAL_STEPS) { "Profile enrichment progress requires exactly $TOTAL_STEPS steps" }
        return statuses.count(CompanyProfileEnrichmentStepStatus::terminal)
    }

    /** 기본 run에 세 종류 step이 중복이나 누락 없이 포함됐는지 검증한다. */
    fun requireCompleteStepSet(types: Collection<CompanyProfileEnrichmentStepType>) {
        require(types.size == TOTAL_STEPS && types.toSet() == STEP_ORDER.toSet()) {
            "Profile enrichment run must contain each required step type exactly once"
        }
    }

    /** terminal step 수에 따라 run의 진행 상태를 결정하며 취소는 별도 명시한다. */
    fun aggregateRunStatus(
        statuses: Collection<CompanyProfileEnrichmentStepStatus>,
        cancelled: Boolean = false,
    ): CompanyProfileEnrichmentRunStatus {
        val completed = completedSteps(statuses)
        return when {
            cancelled -> CompanyProfileEnrichmentRunStatus.CANCELLED
            completed == TOTAL_STEPS -> CompanyProfileEnrichmentRunStatus.COMPLETED
            statuses.any { it != CompanyProfileEnrichmentStepStatus.PENDING } -> CompanyProfileEnrichmentRunStatus.RUNNING
            else -> CompanyProfileEnrichmentRunStatus.PENDING
        }
    }

    const val PROCESSING_TIMEOUT_FAILURE_CATEGORY: String = "PROCESSING_TIMEOUT"
}
