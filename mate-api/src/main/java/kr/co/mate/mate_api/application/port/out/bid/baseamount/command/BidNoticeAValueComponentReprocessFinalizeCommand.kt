package kr.co.mate.mate_api.application.port.out.bid.baseamount.command

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReprocessClaim
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReprocessItem
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReprocessPayload
import java.time.OffsetDateTime

data class BidNoticeAValueComponentReprocessFinalizeCommand(
    val claim: BidNoticeAValueComponentReprocessClaim,
    val payloads: List<BidNoticeAValueComponentReprocessPayload>,
    val items: List<BidNoticeAValueComponentReprocessItem>,
    val hasMore: Boolean,
    val finalizedAt: OffsetDateTime,
)
