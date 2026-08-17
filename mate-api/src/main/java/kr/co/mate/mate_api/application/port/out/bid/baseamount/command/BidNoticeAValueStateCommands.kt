package kr.co.mate.mate_api.application.port.out.bid.baseamount.command

import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import java.time.OffsetDateTime

/** application이 결정한 A 상태 전체를 저장하기 위한 명령이다. */
data class BidNoticeAValueStateSaveCommand(
    val state: BidNoticeAValueState,
    val updatedAt: OffsetDateTime,
)

/** freshness 판정에서 적용된 A 구성항목과 출처를 저장하기 위한 명령이다. */
data class BidNoticeAValueComponentSaveCommand(
    val aValueId: Long,
    val component: BidNoticeAValueComponentValue,
    val sourcePayloadId: Long,
    val sourceOperation: BidNoticeBaseAmountSourceOperation,
    val sourceAt: OffsetDateTime,
    val sourceItemIndex: Int,
    val savedAt: OffsetDateTime,
)
