package kr.co.mate.mate_api.application.port.out.bid.baseamount.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime
import java.util.UUID

/** 수동 요청 생성 transaction에서 잠근 공고 식별자와 불변 업무 유형이다. */
data class BidNoticeBaseAmountManualCollectionNotice(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val businessType: BidType,
)

/** DB에 저장된 수동 재수집 요청과 처리권 문맥이다. */
data class BidNoticeBaseAmountManualCollectionRecord(
    val requestId: Long,
    val manualExecutionId: UUID,
    val idempotencyKey: String,
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val businessType: BidType,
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
