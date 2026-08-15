package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStep
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import java.time.OffsetDateTime
import java.util.UUID

/** step claim·lease fence·retry·terminal 전이를 단일 위치에서 구현하는 persistence 경계다. */
interface CompanyProfileEnrichmentStepPersistencePort {
    /** run의 세 step을 일괄 생성한다. */
    fun insertAll(steps: Collection<CompanyProfileEnrichmentStep>)

    /** 가장 오래된 expired PROCESSING step을 가진 active run 한 건을 잠근다. */
    fun lockRunWithExpiredStep(now: OffsetDateTime): UUID?

    /** run 안의 expired PROCESSING step 한 건을 row lock으로 읽는다. */
    fun findExpiredStepForUpdate(
        runId: UUID,
        now: OffsetDateTime,
    ): CompanyProfileEnrichmentStep?

    /** 지원 executor에 해당하는 due step을 가진 active run 한 건을 잠근다. */
    fun lockRunWithDueStep(
        now: OffsetDateTime,
        supportedTypes: Set<CompanyProfileEnrichmentStepType>,
    ): UUID?

    /** due step 한 건에 attempt와 lease fence를 부여한다. */
    fun claimDueStep(command: ClaimCompanyProfileEnrichmentStepCommand): CompanyProfileEnrichmentStepClaim?

    /** owner·attempt·유효 lease가 일치하는 PROCESSING step을 잠근다. */
    fun findClaimedForUpdate(
        claim: CompanyProfileEnrichmentStepClaim,
        now: OffsetDateTime,
    ): CompanyProfileEnrichmentStep?

    /** owner·run·step·attempt와 active lease를 CAS 검증하고 DB에 저장한 새 lease 시각을 반환한다. */
    fun renewClaimLease(command: RenewCompanyProfileEnrichmentStepLeaseCommand): OffsetDateTime?

    /** 유효 worker failure 또는 expired recovery를 exact retry 상태로 저장한다. */
    fun markTransientFailure(command: FailCompanyProfileEnrichmentStepCommand)

    /** lease fence가 일치하는 step을 terminal 상태로 전환한다. */
    fun markTerminal(command: CompleteCompanyProfileEnrichmentStepCommand)

    /** run의 모든 non-terminal step을 취소하고 변경 건수를 반환한다. */
    fun cancelNonTerminal(
        runId: UUID,
        now: OffsetDateTime,
    ): Int

    /** run progress 집계에 필요한 세 step 상태를 반환한다. */
    fun findStatuses(runId: UUID): List<CompanyProfileEnrichmentStepStatus>
}

/** 지원 step 한 건을 claim할 때 필요한 run·worker·lease 값이다. */
data class ClaimCompanyProfileEnrichmentStepCommand(
    val runId: UUID,
    val supportedTypes: Set<CompanyProfileEnrichmentStepType>,
    val leaseOwner: UUID,
    val claimedAt: OffsetDateTime,
    val leaseUntil: OffsetDateTime,
)

/** executor가 원문 없이 처리할 fenced step claim이다. */
data class CompanyProfileEnrichmentStepClaim(
    val stepId: UUID,
    val runId: UUID,
    val type: CompanyProfileEnrichmentStepType,
    val attemptCount: Int,
    val leaseOwner: UUID,
    val triggerType: CompanyProfileEnrichmentTriggerType,
    val accountBusinessConnectionId: UUID?,
    val companyId: Long?,
)

/** PROCESSING step을 exact retry 상태로 전환하는 값이다. */
data class FailCompanyProfileEnrichmentStepCommand(
    val stepId: UUID,
    val runId: UUID,
    val attemptCount: Int,
    val leaseOwner: UUID?,
    val failedAt: OffsetDateTime,
    val nextAttemptAt: OffsetDateTime?,
    val failureCategory: String,
)

/** PROCESSING step을 terminal 상태로 전환하고 선택적 report provenance를 남기는 값이다. */
data class CompleteCompanyProfileEnrichmentStepCommand(
    val stepId: UUID,
    val runId: UUID,
    val attemptCount: Int,
    val leaseOwner: UUID,
    val status: CompanyProfileEnrichmentStepStatus,
    val reportSnapshotId: UUID?,
    val failureCategory: String?,
    val completedAt: OffsetDateTime,
    val leaseFenceMode: CompanyProfileEnrichmentLeaseFenceMode,
)

/** active worker 완료와 transaction owner의 expired recovery fence를 명시적으로 구분한다. */
enum class CompanyProfileEnrichmentLeaseFenceMode {
    ACTIVE,
    EXPIRED,
}

/** PROCESSING claim의 lease를 외부 period 호출 직전에 안전하게 연장하는 값이다. */
data class RenewCompanyProfileEnrichmentStepLeaseCommand(
    val stepId: UUID,
    val runId: UUID,
    val attemptCount: Int,
    val leaseOwner: UUID,
    val renewedAt: OffsetDateTime,
    val leaseUntil: OffsetDateTime,
)
