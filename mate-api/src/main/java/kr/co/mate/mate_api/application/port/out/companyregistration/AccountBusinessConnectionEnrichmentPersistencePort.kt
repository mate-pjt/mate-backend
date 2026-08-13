package kr.co.mate.mate_api.application.port.out.companyregistration

import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentFailureCategory
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentPolicy
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** 번호-only connection의 나라장터 업종 보강 job을 lease와 fenced completion으로 영속화한다. */
interface AccountBusinessConnectionEnrichmentPersistencePort {
    /** lease가 만료된 네 번째 PROCESSING job 한 건을 terminal FAILED로 회수한다. */
    fun failNextExhaustedLease(command: FailExhaustedConnectionEnrichmentLeaseCommand): Boolean

    /** due 또는 만료 lease job 한 건을 선점하고 외부 호출에 필요한 사업자번호만 반환한다. */
    fun claimNext(command: ClaimAccountBusinessConnectionEnrichmentCommand): AccountBusinessConnectionEnrichmentClaim?

    /** active connection과 동일 lease owner를 확인한 뒤 다음 자동 실행을 예약한다. */
    fun scheduleRetry(command: ScheduleAccountBusinessConnectionEnrichmentRetryCommand): Boolean

    /** exact-match active 업종 한 건만 context로 저장하고 job을 SUCCEEDED로 끝낸다. */
    fun complete(command: CompleteAccountBusinessConnectionEnrichmentCommand): Boolean

    /** 네 번째 실패를 connection과 무관한 terminal job 실패로 기록한다. */
    fun markFailed(command: FailAccountBusinessConnectionEnrichmentCommand): Boolean
}

data class FailExhaustedConnectionEnrichmentLeaseCommand(
    val failureCategory: AccountBusinessConnectionEnrichmentFailureCategory =
        AccountBusinessConnectionEnrichmentFailureCategory.PROCESSING_TIMEOUT,
) {
    init {
        require(failureCategory == AccountBusinessConnectionEnrichmentFailureCategory.PROCESSING_TIMEOUT) {
            "Exhausted lease must use processing timeout category"
        }
    }
}

data class ClaimAccountBusinessConnectionEnrichmentCommand(
    val leaseOwner: UUID,
    val leaseDuration: Duration,
) {
    init {
        require(!leaseDuration.isZero && !leaseDuration.isNegative && leaseDuration <= MAX_LEASE_DURATION) {
            "Connection enrichment lease must be positive and at most five minutes"
        }
    }

    private companion object {
        val MAX_LEASE_DURATION: Duration = Duration.ofMinutes(5)
    }
}

/** 사업자번호를 로그에 노출하지 않는 worker 선점 결과다. */
class AccountBusinessConnectionEnrichmentClaim(
    val jobId: UUID,
    val connectionId: UUID,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val leaseUntil: OffsetDateTime,
    val businessNumber: String,
) {
    init {
        require(attemptCount in 1..AccountBusinessConnectionEnrichmentPolicy.MAX_ATTEMPTS) {
            "Connection enrichment attempt is out of range"
        }
        require(BUSINESS_NUMBER.matches(businessNumber)) { "Connection enrichment business number must contain ten digits" }
    }

    override fun toString(): String =
        "AccountBusinessConnectionEnrichmentClaim(jobId=$jobId, connectionId=$connectionId, " +
            "attemptCount=$attemptCount, leaseUntil=$leaseUntil, businessNumber=[REDACTED])"

    private companion object {
        val BUSINESS_NUMBER = Regex("^[0-9]{10}$")
    }
}

data class AccountBusinessConnectionIndustryCandidate(
    val registrationOrder: Int,
    val code: String,
    val sourceName: String?,
    val representative: Boolean,
) {
    init {
        require(registrationOrder >= 1) { "Nara registration order must be positive" }
        require(code.isNotBlank() && code.length <= 20) { "Invalid Nara industry code" }
        require(sourceName == null || (sourceName.isNotBlank() && sourceName.length <= 200)) {
            "Invalid Nara industry name"
        }
    }
}

data class ScheduleAccountBusinessConnectionEnrichmentRetryCommand(
    val jobId: UUID,
    val connectionId: UUID,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val failureCategory: AccountBusinessConnectionEnrichmentFailureCategory,
) {
    init {
        require(attemptCount in 1 until AccountBusinessConnectionEnrichmentPolicy.MAX_ATTEMPTS) {
            "Only a non-terminal enrichment attempt can be retried"
        }
    }
}

data class CompleteAccountBusinessConnectionEnrichmentCommand(
    val jobId: UUID,
    val connectionId: UUID,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val candidates: List<AccountBusinessConnectionIndustryCandidate>,
) {
    init {
        require(attemptCount in 1..AccountBusinessConnectionEnrichmentPolicy.MAX_ATTEMPTS) {
            "Connection enrichment completion attempt is out of range"
        }
        require(candidates.map { it.registrationOrder }.distinct().size == candidates.size) {
            "Nara industry registration order must be unique"
        }
        require(candidates.map { it.code }.distinct().size == candidates.size) {
            "Nara industry code must be unique"
        }
    }
}

data class FailAccountBusinessConnectionEnrichmentCommand(
    val jobId: UUID,
    val connectionId: UUID,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val failureCategory: AccountBusinessConnectionEnrichmentFailureCategory,
) {
    init {
        require(attemptCount == AccountBusinessConnectionEnrichmentPolicy.MAX_ATTEMPTS) {
            "Only the final enrichment attempt can be terminally failed"
        }
    }
}
