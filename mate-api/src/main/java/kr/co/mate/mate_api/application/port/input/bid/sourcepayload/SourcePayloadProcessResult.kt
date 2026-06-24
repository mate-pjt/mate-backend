package kr.co.mate.mate_api.application.port.input.bid.sourcepayload

import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus

data class SourcePayloadProcessResult(
    val sourcePayloadId: Long,
    val processed: Boolean,
    val status: SourcePayloadStatus?,
    val succeededItemCount: Int,
    val failedItemCount: Int,
) {
    companion object {
        fun skipped(sourcePayloadId: Long): SourcePayloadProcessResult =
            SourcePayloadProcessResult(
                sourcePayloadId = sourcePayloadId,
                processed = false,
                status = null,
                succeededItemCount = 0,
                failedItemCount = 0,
            )
    }
}
