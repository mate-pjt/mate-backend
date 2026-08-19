package kr.co.mate.mate_api.application.port.out.bid.baseamount.command

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime
import java.util.UUID

/** 공고에서 확정한 업무 유형과 함께 수동 재수집 요청을 저장하는 command다. */
data class BidNoticeBaseAmountManualCollectionInsertCommand(
    val manualExecutionId: UUID,
    val idempotencyKey: String,
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val businessType: BidType,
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
