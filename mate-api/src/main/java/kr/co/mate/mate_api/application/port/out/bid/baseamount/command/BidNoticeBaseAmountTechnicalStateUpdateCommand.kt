package kr.co.mate.mate_api.application.port.out.bid.baseamount.command

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import java.time.OffsetDateTime

/** 잠근 단건 재확인 대상에 연속 기술 실패 결과를 반영하는 값이다. */
data class BidNoticeBaseAmountTechnicalStateUpdateCommand(
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val technicalStatus: BidNoticeBaseAmountTechnicalStatus,
    val consecutiveFailureCount: Int,
    val technicalRetryAt: OffsetDateTime?,
    val lastFailureAt: OffsetDateTime,
    val lastFailureCode: String,
    val lastFailureMessage: String,
    val lastFailureRequestKey: String,
    val needsReviewAt: OffsetDateTime?,
    val updatedAt: OffsetDateTime,
)
