package kr.co.mate.mate_api.application.port.out.bid.adminnotice.result

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import java.time.OffsetDateTime

data class AdminBidNoticeSourceTracePageReadModel(
    val items: List<AdminBidNoticeSourceTraceReadModel>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
)

data class AdminBidNoticeSourceTraceReadModel(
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
    val fetchedAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)
