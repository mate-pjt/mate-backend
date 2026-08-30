package kr.co.mate.mate_api.domain.companyprofile

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import java.time.OffsetDateTime
import java.util.UUID

/** 회사 프로필 보강 run의 집계 진행 상태다. */
enum class CompanyProfileEnrichmentRunStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    CANCELLED,
}

/** 회사 프로필 보강 run을 시작한 사용자 흐름과 대상 종류다. */
enum class CompanyProfileEnrichmentTriggerType {
    SIGNUP,
    ADMIN_REFRESH,
}

/** 세 source step을 묶어 회원가입 또는 기존 회사 재조회의 진행률을 표현하는 run이다. */
class CompanyProfileEnrichmentRun(
    val id: UUID,
    val accountBusinessConnectionId: UUID?,
    val companyId: Long?,
    val businessNumber: BusinessNumber,
    val requestedByAccountId: Long,
    val triggerType: CompanyProfileEnrichmentTriggerType,
    val status: CompanyProfileEnrichmentRunStatus,
    val totalSteps: Int,
    val completedSteps: Int,
    val startedAt: OffsetDateTime?,
    val completedAt: OffsetDateTime?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
) {
    init {
        require(requestedByAccountId > 0L) { "Profile enrichment requester account ID must be positive" }
        require(totalSteps == CompanyProfileEnrichmentPolicy.TOTAL_STEPS) {
            "Profile enrichment run must contain exactly ${CompanyProfileEnrichmentPolicy.TOTAL_STEPS} steps"
        }
        require(completedSteps in 0..totalSteps) { "Profile enrichment completed step count is out of range" }
        require(!updatedAt.isBefore(createdAt)) { "Profile enrichment run cannot be updated before creation" }
        requireTargetMatchesTrigger()
        requireStatusLifecycle()
    }

    /** 회원가입은 connection만, 기존 회사 재조회는 company만 대상으로 갖도록 제한한다. */
    private fun requireTargetMatchesTrigger() {
        when (triggerType) {
            CompanyProfileEnrichmentTriggerType.SIGNUP -> {
                require(accountBusinessConnectionId != null && companyId == null) {
                    "Signup profile enrichment must target only an account business connection"
                }
            }

            CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH -> {
                require(accountBusinessConnectionId == null && companyId != null && companyId > 0L) {
                    "Admin refresh profile enrichment must target only a company"
                }
            }
        }
    }

    /** run 상태와 시작·완료 시각 및 terminal step 집계의 조합을 검증한다. */
    private fun requireStatusLifecycle() {
        when (status) {
            CompanyProfileEnrichmentRunStatus.PENDING -> {
                require(completedSteps == 0 && startedAt == null && completedAt == null && updatedAt.isEqual(createdAt)) {
                    "Pending profile enrichment run has an invalid lifecycle"
                }
            }

            CompanyProfileEnrichmentRunStatus.RUNNING -> {
                val started = requireStartedAt()
                require(completedSteps in 0 until totalSteps && completedAt == null && !started.isAfter(updatedAt)) {
                    "Running profile enrichment run has an invalid lifecycle"
                }
            }

            CompanyProfileEnrichmentRunStatus.COMPLETED -> {
                val started = requireStartedAt()
                require(
                    completedSteps == totalSteps &&
                        completedAt?.isEqual(updatedAt) == true &&
                        !requireNotNull(completedAt).isBefore(started),
                ) { "Completed profile enrichment run has an invalid lifecycle" }
            }

            CompanyProfileEnrichmentRunStatus.CANCELLED -> {
                require(
                    completedSteps == totalSteps &&
                        completedAt?.isEqual(updatedAt) == true &&
                        !requireNotNull(completedAt).isBefore(startedAt ?: createdAt),
                ) { "Cancelled profile enrichment run has an invalid lifecycle" }
            }
        }
    }

    private fun requireStartedAt(): OffsetDateTime {
        val started = requireNotNull(startedAt) { "Started profile enrichment run must have a start time" }
        require(!started.isBefore(createdAt)) { "Profile enrichment run cannot start before creation" }
        return started
    }
}
