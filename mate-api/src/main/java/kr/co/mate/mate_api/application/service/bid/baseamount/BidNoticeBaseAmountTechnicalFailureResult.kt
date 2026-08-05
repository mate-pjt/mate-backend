package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import java.time.OffsetDateTime

/** 최종 기술 실패 event 식별자와 멱등 여부 및 현재 backoff 상태다. */
data class BidNoticeBaseAmountTechnicalFailureResult(
    val failureEventId: Long,
    val requestKey: String,
    val duplicate: Boolean,
    val technicalStatus: BidNoticeBaseAmountTechnicalStatus,
    val consecutiveFailureCount: Int,
    val technicalRetryAt: OffsetDateTime?,
    val needsReviewAt: OffsetDateTime?,
)
