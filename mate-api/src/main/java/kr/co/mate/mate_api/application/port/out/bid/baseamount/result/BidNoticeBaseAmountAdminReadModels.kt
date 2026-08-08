package kr.co.mate.mate_api.application.port.out.bid.baseamount.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import java.time.OffsetDateTime
import java.util.UUID

data class BidNoticeBaseAmountCollectionTargetAdminPageReadResult(
    val items: List<BidNoticeBaseAmountCollectionTargetAdminReadModel>,
    val totalElements: Long,
)

data class BidNoticeBaseAmountCollectionTargetAdminReadModel(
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

data class BidNoticeBaseAmountCollectionFailureHistoryReadModel(
    val failureEventId: Long,
    val requestKey: String,
    val collectionRunId: Long,
    val failureSource: BidNoticeBaseAmountCollectionFailureSource,
    val processingJobId: Long?,
    val errorCode: String,
    val errorMessage: String,
    val failedAt: OffsetDateTime,
)

data class BidNoticeBaseAmountManualCollectionAdminPageReadResult(
    val items: List<BidNoticeBaseAmountManualCollectionAdminReadModel>,
    val totalElements: Long,
)

data class BidNoticeBaseAmountManualCollectionAdminReadModel(
    val requestId: Long,
    val manualExecutionId: UUID,
    val idempotencyKey: String,
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val bidNtceNm: String,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val status: BidNoticeBaseAmountManualCollectionStatus,
    val collectionRunId: Long,
    val requestKey: String,
    val processingJobId: Long?,
    val processingStartedAt: OffsetDateTime?,
    val completedAt: OffsetDateTime?,
    val lastErrorCode: String?,
    val lastErrorMessage: String?,
    val requestedByPrincipal: String,
    val requestedByOperatorId: Long?,
    val createdAt: OffsetDateTime,
)

data class BidNoticeBaseAmountManualCollectionAdminDetailReadModel(
    val request: BidNoticeBaseAmountManualCollectionAdminReadModel,
    val job: BidNoticeBaseAmountManualCollectionJobAuditReadModel?,
    val sourcePayload: BidNoticeBaseAmountManualCollectionPayloadAuditReadModel?,
)

data class BidNoticeBaseAmountManualCollectionJobAuditReadModel(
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

data class BidNoticeBaseAmountManualCollectionPayloadAuditReadModel(
    val sourcePayloadId: Long,
    val requestKey: String,
    val collectionRunId: Long?,
    val processingJobId: Long,
    val manualCollectionRequestId: Long,
    val deletedAt: OffsetDateTime?,
)
