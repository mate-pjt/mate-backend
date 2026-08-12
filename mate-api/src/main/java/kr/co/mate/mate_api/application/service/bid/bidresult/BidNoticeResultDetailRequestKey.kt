package kr.co.mate.mate_api.application.service.bid.bidresult

/** 확정된 DETAIL target identity로 page request key의 seed를 만든다. */
object BidNoticeResultDetailRequestKey {
    fun create(
        collectionRunId: Long,
        sourceOperation: BidNoticeResultSourceOperation,
        bidNoticeId: Long,
        bidResultId: Long?,
    ): String =
        buildString {
            append("BID_RESULT_DETAIL:", collectionRunId, ':', sourceOperation.name, ":notice=", bidNoticeId)
            bidResultId?.let { append(":result=", it) }
        }
}
