package kr.co.mate.mate_api.application.port.input.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentReprocessStatus

interface BidNoticeAValueComponentReprocessUseCase {
    fun processNext(): Boolean

    fun retry(requestId: Long): BidNoticeAValueComponentReprocessResult
}

data class BidNoticeAValueComponentReprocessResult(
    val requestId: Long,
    val status: BidNoticeAValueComponentReprocessStatus,
    val lastSourcePayloadId: Long?,
    val processedPayloadCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val duplicate: Boolean,
)
