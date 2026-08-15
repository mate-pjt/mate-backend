package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionJobClaim
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionJobStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionPageResult
import java.time.OffsetDateTime
import java.util.UUID

/** report fan-out job의 claim·recovery·fence·advance 전이를 소유하는 persistence 경계다. */
interface CompanyProfileReportProjectionJobStatePort {
    /** expired PROCESSING job 한 건을 row lock으로 읽는다. */
    fun findExpiredForUpdate(now: OffsetDateTime): CompanyProfileReportProjectionJobState?

    /** due PENDING 또는 TRANSIENT_FAILURE job 한 건을 row lock으로 읽는다. */
    fun findDueForUpdate(now: OffsetDateTime): CompanyProfileReportProjectionJobState?

    /** job에 새 lease version과 owner를 부여한다. */
    fun claim(command: ClaimCompanyProfileReportProjectionJobCommand): CompanyProfileReportProjectionJobClaim?

    /** owner·version·유효 lease가 일치하는 PROCESSING job을 잠근다. */
    fun findClaimedForUpdate(
        claim: CompanyProfileReportProjectionJobClaim,
        now: OffsetDateTime,
    ): CompanyProfileReportProjectionJobState?

    /** 같은 cursor의 page attempt를 exact retry 시각으로 되돌린다. */
    fun markRetry(command: RetryCompanyProfileReportProjectionJobCommand)

    /** 최대 attempt를 사용한 job을 terminal 실패로 닫는다. */
    fun markPermanentFailure(command: FailCompanyProfileReportProjectionJobCommand)

    /** 유효 fence에서 page 결과를 누적하고 cursor 또는 terminal 상태를 갱신한다. */
    fun advance(command: AdvanceCompanyProfileReportProjectionJobCommand)
}

/** durable report projection job의 transaction 상태다. */
data class CompanyProfileReportProjectionJobState(
    val id: UUID,
    val snapshotId: UUID,
    val status: CompanyProfileReportProjectionJobStatus,
    val targetCompanyIdUpperBound: Long,
    val cursorCompanyId: Long,
    val pageAttemptCount: Int,
    val leaseVersion: Long,
    val leaseOwner: UUID?,
    val leaseUntil: OffsetDateTime?,
    val processedCompanyCount: Int,
    val failedCompanyCount: Int,
)

/** due report projection job에 lease를 부여하는 값이다. */
data class ClaimCompanyProfileReportProjectionJobCommand(
    val jobId: UUID,
    val expectedStatus: CompanyProfileReportProjectionJobStatus,
    val leaseOwner: UUID,
    val claimedAt: OffsetDateTime,
    val leaseUntil: OffsetDateTime,
)

/** 실패한 page attempt를 같은 cursor에서 재시도하도록 저장하는 값이다. */
data class RetryCompanyProfileReportProjectionJobCommand(
    val jobId: UUID,
    val expectedStatus: CompanyProfileReportProjectionJobStatus,
    val expectedLeaseOwner: UUID?,
    val expectedLeaseVersion: Long,
    val attemptCount: Int,
    val failedAt: OffsetDateTime,
    val nextAttemptAt: OffsetDateTime,
    val failureCategory: String,
)

/** 최대 page attempt를 소진한 job을 실패로 닫는 값이다. */
data class FailCompanyProfileReportProjectionJobCommand(
    val jobId: UUID,
    val expectedLeaseOwner: UUID?,
    val expectedLeaseVersion: Long,
    val failedAt: OffsetDateTime,
    val failureCategory: String,
)

/** fenced page 결과와 다음 cursor·terminal 판단을 저장하는 값이다. */
data class AdvanceCompanyProfileReportProjectionJobCommand(
    val claim: CompanyProfileReportProjectionJobClaim,
    val page: CompanyProfileReportProjectionPageResult,
    val terminalStatus: CompanyProfileReportProjectionJobStatus?,
    val advancedAt: OffsetDateTime,
)
