package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSourcePayloadIngestResult

data class BidNoticeResultSourcePayloadIngestResponse(
    val sourcePayloadId: Long,
    val processingJobId: Long,
    val requestKey: String,
    val status: String,
    val receivedItemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val excludedItemCount: Int,
    val duplicate: Boolean,
)

fun BidNoticeResultSourcePayloadIngestResult.toResponse() =
    BidNoticeResultSourcePayloadIngestResponse(
        sourcePayloadId,
        processingJobId,
        requestKey,
        status.name,
        receivedItemCount,
        succeededItemCount,
        failedItemCount,
        excludedItemCount,
        duplicate,
    )
