package kr.co.mate.mate_api.application.port.out.bid.bidresult.model

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation

data class BidNoticeResultNoticeKey(
    val bidNoticeNo: String,
    val bidNoticeOrder: String,
)

data class BidNoticeResultExecutionKey(
    val bidNoticeId: Long,
    val bidClassificationNo: String,
    val rebidNo: String,
)

data class BidNoticeResultSourceStateKey(
    val bidResultId: Long,
    val sourceOperation: BidNoticeResultSourceOperation,
)
