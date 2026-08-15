package kr.co.mate.mate_api.domain.companyprofile.projection

import java.time.OffsetDateTime
import java.util.UUID

/** authoritative report fan-out job의 durable 상태다. */
enum class CompanyProfileReportProjectionJobStatus {
    PENDING,
    PROCESSING,
    TRANSIENT_FAILURE,
    COMPLETED,
    PARTIALLY_COMPLETED,
    PERMANENT_FAILURE,
}

/** lease version과 owner를 함께 사용해 stale page 결과를 차단하는 job claim이다. */
data class CompanyProfileReportProjectionJobClaim(
    val jobId: UUID,
    val snapshotId: UUID,
    val targetCompanyIdUpperBound: Long,
    val cursorCompanyId: Long,
    val pageAttemptCount: Int,
    val leaseVersion: Long,
    val leaseOwner: UUID,
    val leaseUntil: OffsetDateTime,
)

/** bounded page가 처리한 회사 수와 안전한 per-company anomaly 수다. */
data class CompanyProfileReportProjectionPageResult(
    val nextCursorCompanyId: Long,
    val processedCompanyCount: Int,
    val failedCompanyCount: Int,
    val failures: List<CompanyProfileReportProjectionCompanyFailure>,
)

/** 원문이나 회사 식별값 없이 저장할 deterministic projection 실패다. */
data class CompanyProfileReportProjectionCompanyFailure(
    val companyId: Long,
    val code: String,
)
