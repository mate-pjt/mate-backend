package kr.co.mate.mate_api.application.port.out.bid.baseamount.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import java.time.OffsetDateTime

/** 잠근 단건 재확인 대상의 현재 기술 상태다. */
data class BidNoticeBaseAmountTechnicalStateResult(
    val technicalStatus: BidNoticeBaseAmountTechnicalStatus,
    val consecutiveFailureCount: Int,
    val technicalRetryAt: OffsetDateTime?,
    val needsReviewAt: OffsetDateTime?,
)

/** @property recheckBaseDate 재확인 기간을 세는 기준일. 마감일이고, 마감일이 없으면 개찰일이다. */
data class BidNoticeBaseAmountTechnicalStateResumeLockResult(
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val recheckBaseDate: OffsetDateTime?,
    val technicalStatus: BidNoticeBaseAmountTechnicalStatus,
    val consecutiveFailureCount: Int,
)
