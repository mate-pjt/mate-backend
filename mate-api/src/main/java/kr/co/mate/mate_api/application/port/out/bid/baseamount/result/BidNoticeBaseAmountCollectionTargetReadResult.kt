package kr.co.mate.mate_api.application.port.out.bid.baseamount.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import java.time.OffsetDateTime

data class BidNoticeBaseAmountCollectionTargetReadResult(
    val items: List<BidNoticeBaseAmountCollectionTargetReadModel>,
    val missingBidEndDateCount: Long,
)

data class BidNoticeBaseAmountCollectionTargetReadModel(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val bidEndDate: OffsetDateTime,
    val nextCheckAt: OffsetDateTime,
    val readyAt: OffsetDateTime = nextCheckAt,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
)
