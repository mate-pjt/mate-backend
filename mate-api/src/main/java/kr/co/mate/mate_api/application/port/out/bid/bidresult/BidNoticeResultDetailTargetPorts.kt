package kr.co.mate.mate_api.application.port.out.bid.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultFailureInsertCommand
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetStage
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import java.time.OffsetDateTime

interface BidNoticeResultDetailTargetSnapshotPort {
    fun lockContext(collectionRunId: Long): BidNoticeResultDetailSnapshotContext?

    fun insertSnapshot(
        collectionRunId: Long,
        targets: List<BidNoticeResultDetailTargetInsertItem>,
        finalizedAt: OffsetDateTime,
    ): BidNoticeResultDetailSnapshotRecord

    fun validateStoredSnapshot(collectionRunId: Long): BidNoticeResultDetailSnapshotRecord
}

data class BidNoticeResultDetailSnapshotContext(
    val operationStatus: NaraCollectionRunOperationStatus,
    val existingMarker: BidNoticeResultDetailSnapshotRecord?,
    val recheckSelectedTargetCount: Int?,
    val summaryJobStatuses: List<String>,
    val summaryTargets: List<BidNoticeResultSummaryTargetState>,
    val discoveries: List<BidNoticeResultDetailCandidate>,
    val windowSummaryPageInvariantViolationCount: Long,
    val initialSelectedTargetCount: Int? = null,
)

data class BidNoticeResultDetailSnapshotRecord(
    val selectedTargetCount: Int,
)

data class BidNoticeResultSummaryTargetState(
    val id: Long,
    val outcome: String,
)

data class BidNoticeResultDetailCandidate(
    val bidResultId: Long,
    val bidNoticeId: Long,
    val bidNoticeNo: String,
    val bidNoticeOrder: String,
    val businessType: BidType,
    val resultStatus: String,
    val sourceStates: Map<BidNoticeResultSourceOperation, String>,
)

data class BidNoticeResultDetailTargetInsertItem(
    val sourceOperation: BidNoticeResultSourceOperation,
    val businessType: BidType,
    val bidNoticeId: Long,
    val bidResultId: Long?,
    val targetResultIds: List<Long>,
    val directRequestKey: String,
)

interface BidNoticeResultUnresolvedTargetQueryPort {
    fun find(
        collectionRunId: Long,
        afterTargetId: Long?,
        limit: Int,
    ): BidNoticeResultUnresolvedTargetPage
}

data class BidNoticeResultUnresolvedTargetPage(
    val markerCount: Int?,
    val detailTargetCount: Int,
    val deletedNoticePendingTargetCount: Int,
    val targets: List<BidNoticeResultUnresolvedTargetRecord>,
)

data class BidNoticeResultUnresolvedTargetRecord(
    val targetId: Long,
    val targetStage: BidNoticeResultTargetStage,
    val sourceOperation: BidNoticeResultSourceOperation,
    val businessType: BidType,
    val bidNoticeId: Long,
    val bidNoticeNo: String,
    val bidNoticeOrder: String,
    val bidResultId: Long?,
    val bidClassificationNo: String?,
    val rebidNo: String?,
    val directRequestKey: String,
)

interface BidNoticeResultTargetFailurePort {
    fun lockTarget(targetId: Long): BidNoticeResultFailureTargetRecord?

    fun findFailure(targetId: Long): BidNoticeResultFailureRecord?

    fun insertFailure(command: BidNoticeResultFailureInsertCommand): BidNoticeResultFailureRecord
}

data class BidNoticeResultFailureTargetRecord(
    val targetId: Long,
    val collectionRunId: Long,
    val sourceOperation: BidNoticeResultSourceOperation,
    val businessType: BidType,
    val directRequestKey: String,
    val outcome: String,
    val expectedPayloadCount: Int?,
)

data class BidNoticeResultFailureRecord(
    val id: Long,
    val targetId: Long,
    val directRequestKey: String,
    val failedPageNo: Int,
)
