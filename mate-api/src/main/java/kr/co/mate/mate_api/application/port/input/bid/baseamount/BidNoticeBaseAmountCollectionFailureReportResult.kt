package kr.co.mate.mate_api.application.port.input.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import java.time.OffsetDateTime

/** 기술 실패 보고 후 대상에 적용된 backoff 상태다. */
data class BidNoticeBaseAmountCollectionFailureReportResult(
    val requestKey: String,
    val duplicate: Boolean,
    val technicalStatus: BidNoticeBaseAmountTechnicalStatus,
    val consecutiveFailureCount: Int,
    val technicalRetryAt: OffsetDateTime?,
    val needsReviewAt: OffsetDateTime?,
)
