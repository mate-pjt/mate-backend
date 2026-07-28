package kr.co.mate.mate_api.application.port.input.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import java.time.OffsetDateTime

/** Airflow가 나라장터 단건 API를 호출할 재확인 대상 목록이다. */
data class BidNoticeBaseAmountCollectionTargetResult(
    val items: List<BidNoticeBaseAmountCollectionTargetItem>,
)

data class BidNoticeBaseAmountCollectionTargetItem(
    val requestKey: String,
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val bidEndDate: OffsetDateTime,
    val nextCheckAt: OffsetDateTime,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
)
