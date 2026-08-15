package kr.co.mate.mate_api.domain.companyprofile

import java.time.OffsetDateTime
import java.util.UUID

/** 회사 프로필 보강 step의 실행 상태이며 terminal 여부를 함께 제공한다. */
enum class CompanyProfileEnrichmentStepStatus(
    val terminal: Boolean,
) {
    PENDING(false),
    PROCESSING(false),
    TRANSIENT_FAILURE(false),
    SUCCESS(true),
    NO_DATA(true),
    IDENTITY_MISMATCH(true),
    PERMANENT_FAILURE(true),
    CANCELLED(true),
}

/** 기본 회사 프로필 보강 run이 실행하는 세 source 작업이다. */
enum class CompanyProfileEnrichmentStepType {
    NARA_REGISTERED_INDUSTRIES,
    G2B_CAPABILITY_REPORT,
    PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE,
}

/** source 한 건의 재시도와 lease fence 생명주기를 표현하는 step이다. */
class CompanyProfileEnrichmentStep(
    val id: UUID,
    val runId: UUID,
    val type: CompanyProfileEnrichmentStepType,
    val status: CompanyProfileEnrichmentStepStatus,
    val attemptCount: Int,
    val nextAttemptAt: OffsetDateTime?,
    val leaseOwner: UUID?,
    val leaseUntil: OffsetDateTime?,
    val lastAttemptStartedAt: OffsetDateTime?,
    lastFailureCategory: String?,
    val completedAt: OffsetDateTime?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
) {
    val lastFailureCategory: String? = lastFailureCategory?.trim()

    init {
        require(attemptCount in 0..CompanyProfileEnrichmentPolicy.MAX_ATTEMPTS) {
            "Profile enrichment step attempt count is out of range"
        }
        require(!updatedAt.isBefore(createdAt)) { "Profile enrichment step cannot be updated before creation" }
        require((leaseOwner == null) == (leaseUntil == null)) {
            "Profile enrichment lease owner and lease until must be both present or both absent"
        }
        require(this.lastFailureCategory == null || this.lastFailureCategory.isNotEmpty()) {
            "Profile enrichment failure category must not be blank"
        }
        require(this.lastFailureCategory == null || this.lastFailureCategory.length <= MAX_FAILURE_CATEGORY_LENGTH) {
            "Profile enrichment failure category is too long"
        }
        requireStatusLifecycle()
    }

    /** 상태별 attempt, lease, 실패 분류, 완료 시각 조합을 검증한다. */
    private fun requireStatusLifecycle() {
        when (status) {
            CompanyProfileEnrichmentStepStatus.PENDING ->
                require(
                    attemptCount == 0 &&
                        nextAttemptAt?.isEqual(createdAt) == true &&
                        leaseOwner == null &&
                        lastAttemptStartedAt == null &&
                        lastFailureCategory == null &&
                        completedAt == null &&
                        updatedAt.isEqual(createdAt),
                ) { "Pending profile enrichment step has an invalid lifecycle" }

            CompanyProfileEnrichmentStepStatus.PROCESSING -> {
                val started = requireStartedAttempt()
                require(
                    nextAttemptAt == null &&
                        leaseOwner != null &&
                        requireNotNull(leaseUntil).isAfter(started) &&
                        lastFailureCategory == null &&
                        completedAt == null &&
                        updatedAt.isEqual(started),
                ) { "Processing profile enrichment step has an invalid lifecycle" }
            }

            CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE -> {
                requireStartedAttempt()
                val retryAt = requireNotNull(CompanyProfileEnrichmentPolicy.nextAttemptAt(attemptCount, updatedAt))
                require(
                    attemptCount < CompanyProfileEnrichmentPolicy.MAX_ATTEMPTS &&
                        nextAttemptAt?.isEqual(retryAt) == true &&
                        leaseOwner == null &&
                        lastFailureCategory != null &&
                        completedAt == null,
                ) { "Transiently failed profile enrichment step has an invalid lifecycle" }
            }

            CompanyProfileEnrichmentStepStatus.SUCCESS,
            CompanyProfileEnrichmentStepStatus.NO_DATA,
            -> {
                requireStartedAttempt()
                requireTerminalLifecycle(expectFailure = false)
            }

            CompanyProfileEnrichmentStepStatus.IDENTITY_MISMATCH,
            CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
            -> {
                requireStartedAttempt()
                requireTerminalLifecycle(expectFailure = true)
            }

            CompanyProfileEnrichmentStepStatus.CANCELLED -> {
                require(
                    nextAttemptAt == null &&
                        leaseOwner == null &&
                        lastFailureCategory == null &&
                        completedAt?.isEqual(updatedAt) == true &&
                        (
                            (attemptCount == 0 && lastAttemptStartedAt == null) ||
                                (attemptCount > 0 && validStartedAttemptTime())
                        ),
                ) { "Cancelled profile enrichment step has an invalid lifecycle" }
            }
        }
    }

    private fun requireStartedAttempt(): OffsetDateTime {
        require(attemptCount in 1..CompanyProfileEnrichmentPolicy.MAX_ATTEMPTS) {
            "Started profile enrichment step must have an attempted execution"
        }
        val started = requireNotNull(lastAttemptStartedAt) { "Started profile enrichment step must have a start time" }
        require(!started.isBefore(createdAt) && !started.isAfter(updatedAt)) {
            "Profile enrichment attempt time is outside the step lifecycle"
        }
        return started
    }

    private fun validStartedAttemptTime(): Boolean = lastAttemptStartedAt?.let { !it.isBefore(createdAt) && !it.isAfter(updatedAt) } == true

    /** terminal 성공·실패 상태가 lease를 해제하고 완료 시각에 맞춰 닫혔는지 검증한다. */
    private fun requireTerminalLifecycle(expectFailure: Boolean) {
        require(
            nextAttemptAt == null &&
                leaseOwner == null &&
                (lastFailureCategory != null) == expectFailure &&
                completedAt?.isEqual(updatedAt) == true,
        ) { "Terminal profile enrichment step has an invalid lifecycle" }
    }

    private companion object {
        const val MAX_FAILURE_CATEGORY_LENGTH = 80
    }
}
