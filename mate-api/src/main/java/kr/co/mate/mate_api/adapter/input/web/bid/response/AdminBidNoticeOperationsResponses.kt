package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeDataQualityStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityIssueCode
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualitySeverity
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTraceErrorCode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import java.time.OffsetDateTime

data class AdminBidNoticeQualityResponse(
    val bidNoticeId: Long,
    val status: AdminBidNoticeDataQualityStatus,
    val issueCount: Int,
    val issues: List<AdminBidNoticeQualityIssueResponse>,
    val revision: String,
)

data class AdminBidNoticeQualityIssueResponse(
    val code: AdminBidNoticeQualityIssueCode,
    val label: String,
    val description: String,
    val severity: AdminBidNoticeQualitySeverity,
)

data class AdminBidNoticeSourceTracePageResponse(
    val items: List<AdminBidNoticeSourceTraceItemResponse>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
    val hasNext: Boolean,
)

data class AdminBidNoticeSourceTraceItemResponse(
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
