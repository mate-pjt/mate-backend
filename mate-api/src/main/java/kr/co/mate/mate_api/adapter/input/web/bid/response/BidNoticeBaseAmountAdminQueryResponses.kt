package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionFailureHistoryItem
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminDetailResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminItem
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminPageResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetResumeResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminDetailResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminItem
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminPageResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionJobAuditItem
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionPayloadAuditItem
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import java.time.OffsetDateTime
import java.util.UUID

data class BidNoticeBaseAmountCollectionTargetAdminPageResponse(
    val items: List<BidNoticeBaseAmountCollectionTargetAdminItemResponse>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
    val hasNext: Boolean,
)

data class BidNoticeBaseAmountCollectionTargetAdminItemResponse(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val bidNtceNm: String,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val businessStatus: String,
    val technicalStatus: BidNoticeBaseAmountTechnicalStatus,
    val consecutiveFailureCount: Int,
    val technicalRetryAt: OffsetDateTime?,
    val lastFailureAt: OffsetDateTime?,
    val lastFailureCode: String?,
    val lastFailureMessage: String?,
    val needsReviewAt: OffsetDateTime?,
    val lastResumedAt: OffsetDateTime?,
)

data class BidNoticeBaseAmountCollectionTargetAdminDetailResponse(
    val target: BidNoticeBaseAmountCollectionTargetAdminItemResponse,
    val recentFailures: List<BidNoticeBaseAmountCollectionFailureHistoryResponse>,
)

data class BidNoticeBaseAmountCollectionFailureHistoryResponse(
    val failureEventId: Long,
    val requestKey: String,
    val collectionRunId: Long,
    val failureSource: BidNoticeBaseAmountCollectionFailureSource,
    val processingJobId: Long?,
    val errorCode: String,
    val errorMessage: String,
    val failedAt: OffsetDateTime,
)

data class BidNoticeBaseAmountCollectionTargetResumeResponse(
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val technicalStatus: BidNoticeBaseAmountTechnicalStatus,
    val consecutiveFailureCount: Int,
    val technicalRetryAt: OffsetDateTime?,
    val needsReviewAt: OffsetDateTime?,
    val lastResumedAt: OffsetDateTime,
)

data class BidNoticeBaseAmountManualCollectionAdminPageResponse(
    val items: List<BidNoticeBaseAmountManualCollectionAdminItemResponse>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
    val hasNext: Boolean,
)

data class BidNoticeBaseAmountManualCollectionAdminItemResponse(
    val requestId: Long,
    val manualExecutionId: UUID,
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val bidNtceNm: String,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val status: BidNoticeBaseAmountManualCollectionStatus,
    val collectionRunId: Long,
    val processingJobId: Long?,
    val processingStartedAt: OffsetDateTime?,
    val completedAt: OffsetDateTime?,
    val lastErrorCode: String?,
    val lastErrorMessage: String?,
    val requestedByPrincipal: String,
    val requestedByOperatorId: Long?,
    val createdAt: OffsetDateTime,
)

data class BidNoticeBaseAmountManualCollectionAdminDetailResponse(
    val request: BidNoticeBaseAmountManualCollectionAdminItemResponse,
    val idempotencyKey: String,
    val requestKey: String,
    val job: BidNoticeBaseAmountManualCollectionJobAuditResponse?,
    val sourcePayload: BidNoticeBaseAmountManualCollectionPayloadAuditResponse?,
)

data class BidNoticeBaseAmountManualCollectionJobAuditResponse(
    val jobId: Long,
    val requestKey: String,
    val collectionRunId: Long?,
    val status: NaraSourcePayloadJobStatus,
    val itemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val excludedItemCount: Int,
    val deletedAt: OffsetDateTime?,
)

data class BidNoticeBaseAmountManualCollectionPayloadAuditResponse(
    val sourcePayloadId: Long,
    val requestKey: String,
    val collectionRunId: Long?,
    val processingJobId: Long,
    val manualCollectionRequestId: Long,
    val deletedAt: OffsetDateTime?,
)

fun BidNoticeBaseAmountCollectionTargetAdminPageResult.toResponse() =
    BidNoticeBaseAmountCollectionTargetAdminPageResponse(
        items = items.map(BidNoticeBaseAmountCollectionTargetAdminItem::toResponse),
        page = page,
        size = size,
        totalElements = totalElements,
        totalPages = totalPages,
        hasNext = hasNext,
    )

fun BidNoticeBaseAmountCollectionTargetAdminDetailResult.toResponse() =
    BidNoticeBaseAmountCollectionTargetAdminDetailResponse(
        target = target.toResponse(),
        recentFailures = recentFailures.map(BidNoticeBaseAmountCollectionFailureHistoryItem::toResponse),
    )

fun BidNoticeBaseAmountCollectionTargetResumeResult.toResponse() =
    BidNoticeBaseAmountCollectionTargetResumeResponse(
        bidNoticeId = bidNoticeId,
        targetType = targetType,
        technicalStatus = technicalStatus,
        consecutiveFailureCount = consecutiveFailureCount,
        technicalRetryAt = technicalRetryAt,
        needsReviewAt = needsReviewAt,
        lastResumedAt = lastResumedAt,
    )

fun BidNoticeBaseAmountManualCollectionAdminPageResult.toResponse() =
    BidNoticeBaseAmountManualCollectionAdminPageResponse(
        items = items.map(BidNoticeBaseAmountManualCollectionAdminItem::toResponse),
        page = page,
        size = size,
        totalElements = totalElements,
        totalPages = totalPages,
        hasNext = hasNext,
    )

fun BidNoticeBaseAmountManualCollectionAdminDetailResult.toResponse() =
    BidNoticeBaseAmountManualCollectionAdminDetailResponse(
        request = request.toResponse(),
        idempotencyKey = idempotencyKey,
        requestKey = requestKey,
        job = job?.toResponse(),
        sourcePayload = sourcePayload?.toResponse(),
    )

private fun BidNoticeBaseAmountCollectionTargetAdminItem.toResponse() =
    BidNoticeBaseAmountCollectionTargetAdminItemResponse(
        bidNoticeId,
        bidNtceNo,
        bidNtceOrd,
        bidNtceNm,
        targetType,
        businessStatus,
        technicalStatus,
        consecutiveFailureCount,
        technicalRetryAt,
        lastFailureAt,
        lastFailureCode,
        lastFailureMessage,
        needsReviewAt,
        lastResumedAt,
    )

private fun BidNoticeBaseAmountCollectionFailureHistoryItem.toResponse() =
    BidNoticeBaseAmountCollectionFailureHistoryResponse(
        failureEventId,
        requestKey,
        collectionRunId,
        failureSource,
        processingJobId,
        errorCode,
        errorMessage,
        failedAt,
    )

private fun BidNoticeBaseAmountManualCollectionAdminItem.toResponse() =
    BidNoticeBaseAmountManualCollectionAdminItemResponse(
        requestId = requestId,
        manualExecutionId = manualExecutionId,
        bidNoticeId = bidNoticeId,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        bidNtceNm = bidNtceNm,
        targetType = targetType,
        status = status,
        collectionRunId = collectionRunId,
        processingJobId = processingJobId,
        processingStartedAt = processingStartedAt,
        completedAt = completedAt,
        lastErrorCode = lastErrorCode,
        lastErrorMessage = lastErrorMessage,
        requestedByPrincipal = requestedByPrincipal,
        requestedByOperatorId = requestedByOperatorId,
        createdAt = createdAt,
    )

private fun BidNoticeBaseAmountManualCollectionJobAuditItem.toResponse() =
    BidNoticeBaseAmountManualCollectionJobAuditResponse(
        jobId,
        requestKey,
        collectionRunId,
        status,
        itemCount,
        succeededItemCount,
        failedItemCount,
        excludedItemCount,
        deletedAt,
    )

private fun BidNoticeBaseAmountManualCollectionPayloadAuditItem.toResponse() =
    BidNoticeBaseAmountManualCollectionPayloadAuditResponse(
        sourcePayloadId,
        requestKey,
        collectionRunId,
        processingJobId,
        manualCollectionRequestId,
        deletedAt,
    )
