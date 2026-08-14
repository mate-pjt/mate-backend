package kr.co.mate.mate_api.application.port.out.bid.baseamount.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import java.time.OffsetDateTime
import java.util.UUID

data class BidNoticeBaseAmountManualCollectionNotice(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
)

data class BidNoticeBaseAmountManualCollectionRecord(
    val requestId: Long,
    val manualExecutionId: UUID,
    val idempotencyKey: String,
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val status: BidNoticeBaseAmountManualCollectionStatus,
    val collectionRunId: Long,
    val requestKey: String,
    val processingJobId: Long?,
    val processingToken: UUID?,
    val processingStartedAt: OffsetDateTime?,
    val createdAt: OffsetDateTime,
    val requestedByPrincipal: String,
    val requestedByOperatorId: Long?,
    val completedAt: OffsetDateTime?,
)

data class BidNoticeBaseAmountManualCollectionPendingRecord(
    val requestId: Long,
    val createdAt: OffsetDateTime,
)

data class BidNoticeBaseAmountManualCollectionStaleRecord(
    val requestId: Long,
    val processingJobId: Long?,
    val processingToken: UUID,
)
