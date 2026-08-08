package kr.co.mate.mate_api.application.port.out.bid.baseamount.command

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import java.time.OffsetDateTime
import java.util.UUID

data class BidNoticeBaseAmountManualCollectionInsertCommand(
    val manualExecutionId: UUID,
    val idempotencyKey: String,
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val collectionRunId: Long,
    val requestKey: String,
    val requestedByPrincipal: String,
    val requestedByOperatorId: Long?,
    val createdAt: OffsetDateTime,
)

data class BidNoticeBaseAmountManualCollectionCompleteCommand(
    val requestId: Long,
    val processingJobId: Long,
    val status: BidNoticeBaseAmountManualCollectionStatus,
    val completedAt: OffsetDateTime,
)

data class BidNoticeBaseAmountManualCollectionFailCommand(
    val requestId: Long,
    val processingJobId: Long?,
    val errorCode: String,
    val errorMessage: String,
    val completedAt: OffsetDateTime,
)
