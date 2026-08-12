package kr.co.mate.mate_api.application.port.out.bid.bidresult.command

import java.time.OffsetDateTime

data class BidNoticeResultFailureInsertCommand(
    val targetId: Long,
    val directRequestKey: String,
    val failedPageNo: Int,
    val errorType: String,
    val errorCode: String,
    val errorMessage: String,
    val retryable: Boolean,
    val failedAt: OffsetDateTime,
)
