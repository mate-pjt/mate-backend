package kr.co.mate.mate_api.application.port.out.companymerge

import java.time.OffsetDateTime
import java.util.UUID

interface CompanyMergeCleanupPersistencePort {
    fun claimNext(command: ClaimCompanyMergeCleanupCommand): CompanyMergeCleanupClaim?

    fun complete(
        claim: CompanyMergeCleanupClaim,
        completedAt: OffsetDateTime,
    ): CompanyMergeCleanupCompletion

    fun markRetry(command: RetryCompanyMergeCleanupCommand): Boolean
}

data class ClaimCompanyMergeCleanupCommand(
    val leaseOwner: UUID,
    val claimedAt: OffsetDateTime,
    val leaseUntil: OffsetDateTime,
)

data class CompanyMergeCleanupClaim(
    val jobId: Long,
    val caseId: Long,
    val sourceCompanyId: Long,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val leaseUntil: OffsetDateTime,
)

enum class CompanyMergeCleanupCompletion {
    COMPLETED,
    DOCUMENTS_PENDING,
    LOST_LEASE,
}

data class RetryCompanyMergeCleanupCommand(
    val jobId: Long,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val failedAt: OffsetDateTime,
    val nextAttemptAt: OffsetDateTime,
)
