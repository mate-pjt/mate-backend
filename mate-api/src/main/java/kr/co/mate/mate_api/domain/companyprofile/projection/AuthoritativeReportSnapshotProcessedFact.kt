package kr.co.mate.mate_api.domain.companyprofile.projection

import java.time.OffsetDateTime
import java.util.UUID

/** PROCESSED snapshot CAS와 같은 transaction에서 durable fan-out job으로 기록할 사실이다. */
data class AuthoritativeReportSnapshotProcessedFact(
    val snapshotId: UUID,
    val processedAt: OffsetDateTime,
)
