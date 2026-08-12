package kr.co.mate.mate_api.application.service.bid.bidresult

import java.time.OffsetDateTime

/** Backend가 확정한 SUMMARY target identity로 direct 호출 seed를 만든다. */
object BidNoticeResultRecheckRequestKey {
    fun create(
        collectionRunId: Long,
        sourceOperation: BidNoticeResultSourceOperation,
        bidNoticeId: Long,
        phase: BidNoticeResultRecheckPhase,
        selectedNextCheckAt: OffsetDateTime,
    ): String =
        "BID_RESULT_RECHECK:$collectionRunId:${sourceOperation.name}:" +
            "notice=$bidNoticeId:phase=${phase.name}:due=${selectedNextCheckAt.toInstant()}"
}
