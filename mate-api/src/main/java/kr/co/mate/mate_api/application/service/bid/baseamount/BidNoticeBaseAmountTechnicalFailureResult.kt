package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import java.time.OffsetDateTime

/** 최종 기술 실패 반영 후의 멱등 여부와 현재 backoff 상태다. */
data class BidNoticeBaseAmountTechnicalFailureResult(
    val requestKey: String,
    val duplicate: Boolean,
    val technicalStatus: BidNoticeBaseAmountTechnicalStatus,
    val consecutiveFailureCount: Int,
    val technicalRetryAt: OffsetDateTime?,
    val needsReviewAt: OffsetDateTime?,
)
