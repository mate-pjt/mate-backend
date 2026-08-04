package kr.co.mate.mate_api.application.port.out.bid.baseamount.command

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import java.time.OffsetDateTime

/** 정상 데이터 또는 정상 0건 확인 후 연속 기술 실패만 초기화하는 값이다. */
data class BidNoticeBaseAmountTechnicalStateResetCommand(
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val resetAt: OffsetDateTime,
)

data class BidNoticeBaseAmountTechnicalStateResumeCommand(
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val resumedAt: OffsetDateTime,
)
