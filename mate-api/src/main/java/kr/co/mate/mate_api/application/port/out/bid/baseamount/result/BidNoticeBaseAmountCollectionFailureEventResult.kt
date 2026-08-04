package kr.co.mate.mate_api.application.port.out.bid.baseamount.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType

/** 저장됐거나 기존에 존재하던 대상별 기술 실패 감사 이력이다. */
data class BidNoticeBaseAmountCollectionFailureEventResult(
    val id: Long,
    val requestKey: String,
    val collectionRunId: Long,
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val failureSource: BidNoticeBaseAmountCollectionFailureSource,
    val processingJobId: Long?,
    val duplicate: Boolean,
)
