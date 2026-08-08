package kr.co.mate.mate_api.application.port.input.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import java.time.OffsetDateTime
import java.util.UUID

interface BidNoticeBaseAmountCollectionTargetAdminQueryUseCase {
    fun findTargets(query: BidNoticeBaseAmountCollectionTargetAdminPageQuery): BidNoticeBaseAmountCollectionTargetAdminPageResult

    fun findTarget(query: BidNoticeBaseAmountCollectionTargetAdminDetailQuery): BidNoticeBaseAmountCollectionTargetAdminDetailResult
}

data class BidNoticeBaseAmountCollectionTargetAdminPageQuery(
    val technicalStatus: BidNoticeBaseAmountTechnicalStatus?,
    val businessStatus: String?,
    val targetType: BidNoticeBaseAmountCollectionTargetType?,
    val bidNoticeNo: String?,
    val keyword: String?,
    val lastFailureFrom: OffsetDateTime?,
    val lastFailureTo: OffsetDateTime?,
    val page: Int,
    val size: Int,
    val sort: BidNoticeBaseAmountCollectionTargetAdminSort,
) {
    val offset: Int
        get() = page * size

    companion object {
        const val DEFAULT_PAGE = 0
        const val DEFAULT_SIZE = 20
        const val MAX_SIZE = 100
    }
}

enum class BidNoticeBaseAmountCollectionTargetAdminSort(
    val parameterValue: String,
) {
    LAST_FAILURE_DESC("lastFailureAt,desc"),
    NEEDS_REVIEW_DESC("needsReviewAt,desc"),
    BID_NOTICE_ID_ASC("bidNoticeId,asc"),
}

data class BidNoticeBaseAmountCollectionTargetAdminDetailQuery(
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
)

data class BidNoticeBaseAmountCollectionTargetAdminPageResult(
    val items: List<BidNoticeBaseAmountCollectionTargetAdminItem>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
) {
    val totalPages: Int
        get() = if (totalElements == 0L) 0 else ((totalElements + size - 1) / size).toInt()
    val hasNext: Boolean
        get() = page + 1 < totalPages
}

data class BidNoticeBaseAmountCollectionTargetAdminItem(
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

data class BidNoticeBaseAmountCollectionTargetAdminDetailResult(
    val target: BidNoticeBaseAmountCollectionTargetAdminItem,
    val recentFailures: List<BidNoticeBaseAmountCollectionFailureHistoryItem>,
)

data class BidNoticeBaseAmountCollectionFailureHistoryItem(
    val failureEventId: Long,
    val requestKey: String,
    val collectionRunId: Long,
    val failureSource: BidNoticeBaseAmountCollectionFailureSource,
    val processingJobId: Long?,
    val errorCode: String,
    val errorMessage: String,
    val failedAt: OffsetDateTime,
)

fun interface BidNoticeBaseAmountCollectionTargetResumeUseCase {
    fun resume(command: BidNoticeBaseAmountCollectionTargetResumeCommand): BidNoticeBaseAmountCollectionTargetResumeResult
}

data class BidNoticeBaseAmountCollectionTargetResumeCommand(
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
)

data class BidNoticeBaseAmountCollectionTargetResumeResult(
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val technicalStatus: BidNoticeBaseAmountTechnicalStatus,
    val consecutiveFailureCount: Int,
    val technicalRetryAt: OffsetDateTime?,
    val needsReviewAt: OffsetDateTime?,
    val lastResumedAt: OffsetDateTime,
)

interface BidNoticeBaseAmountManualCollectionAdminQueryUseCase {
    fun findRequests(query: BidNoticeBaseAmountManualCollectionAdminPageQuery): BidNoticeBaseAmountManualCollectionAdminPageResult

    fun findRequest(requestId: Long): BidNoticeBaseAmountManualCollectionAdminDetailResult
}

data class BidNoticeBaseAmountManualCollectionAdminPageQuery(
    val status: BidNoticeBaseAmountManualCollectionStatus?,
    val targetType: BidNoticeBaseAmountCollectionTargetType?,
    val bidNoticeNo: String?,
    val keyword: String?,
    val requestedFrom: OffsetDateTime?,
    val requestedTo: OffsetDateTime?,
    val requestedBy: String?,
    val page: Int,
    val size: Int,
    val sort: BidNoticeBaseAmountManualCollectionAdminSort,
) {
    val offset: Int
        get() = page * size

    companion object {
        const val DEFAULT_PAGE = 0
        const val DEFAULT_SIZE = 20
        const val MAX_SIZE = 100
    }
}

enum class BidNoticeBaseAmountManualCollectionAdminSort(
    val parameterValue: String,
) {
    CREATED_DESC("createdAt,desc"),
    COMPLETED_DESC("completedAt,desc"),
}

data class BidNoticeBaseAmountManualCollectionAdminPageResult(
    val items: List<BidNoticeBaseAmountManualCollectionAdminItem>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
) {
    val totalPages: Int
        get() = if (totalElements == 0L) 0 else ((totalElements + size - 1) / size).toInt()
    val hasNext: Boolean
        get() = page + 1 < totalPages
}

data class BidNoticeBaseAmountManualCollectionAdminItem(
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

data class BidNoticeBaseAmountManualCollectionAdminDetailResult(
    val request: BidNoticeBaseAmountManualCollectionAdminItem,
    val idempotencyKey: String,
    val requestKey: String,
    val job: BidNoticeBaseAmountManualCollectionJobAuditItem?,
    val sourcePayload: BidNoticeBaseAmountManualCollectionPayloadAuditItem?,
)

data class BidNoticeBaseAmountManualCollectionJobAuditItem(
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

data class BidNoticeBaseAmountManualCollectionPayloadAuditItem(
    val sourcePayloadId: Long,
    val requestKey: String,
    val collectionRunId: Long?,
    val processingJobId: Long,
    val manualCollectionRequestId: Long,
    val deletedAt: OffsetDateTime?,
)
