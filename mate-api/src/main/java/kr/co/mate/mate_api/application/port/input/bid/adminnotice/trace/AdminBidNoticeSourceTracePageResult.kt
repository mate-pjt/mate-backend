package kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import java.time.OffsetDateTime

data class AdminBidNoticeSourceTracePageResult(
    val items: List<AdminBidNoticeSourceTraceItemResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
) {
    val totalPages: Int
        get() = if (size <= 0 || totalElements == 0L) 0 else ((totalElements + size - 1) / size).toInt()
    val hasNext: Boolean
        get() = page + 1 < totalPages
}

data class AdminBidNoticeSourceTraceItemResult(
    val operation: NaraCollectionRunOperation,
    val sourceEndpoint: String,
    val requestKey: String,
    val sourcePayloadId: Long,
    val processingJobId: Long,
    val collectionRunId: Long?,
    val jobStatus: NaraSourcePayloadJobStatus,
    val processingAttemptCount: Int,
    val itemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val excludedItemCount: Int,
    val errorCode: AdminBidNoticeSourceTraceErrorCode?,
    val safeErrorSummary: String?,
    val fetchedAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)

enum class AdminBidNoticeSourceTraceErrorCode {
    SOURCE_JOB_FAILED,
    SOURCE_JOB_PARTIALLY_PROCESSED,
}
