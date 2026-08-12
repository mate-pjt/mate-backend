package kr.co.mate.mate_api.application.port.out.bid.bidresult.command

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDueGroup
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import java.time.OffsetDateTime

data class BidNoticeResultRecheckSnapshotInsertCommand(
    val collectionRunId: Long,
    val requestedLimit: Int,
    val targets: List<BidNoticeResultRecheckTargetInsertItem>,
    val createdAt: OffsetDateTime,
)

data class BidNoticeResultRecheckTargetInsertItem(
    val group: BidNoticeResultDueGroup,
    val sourceOperation: BidNoticeResultSourceOperation,
    val requestKey: String,
)
