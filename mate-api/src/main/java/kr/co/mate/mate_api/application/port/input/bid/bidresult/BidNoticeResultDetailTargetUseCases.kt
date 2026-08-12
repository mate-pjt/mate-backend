package kr.co.mate.mate_api.application.port.input.bid.bidresult

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultExternalFailureType
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetBinding
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import java.time.OffsetDateTime

fun interface BidNoticeResultDetailTargetSnapshotUseCase {
    fun create(collectionRunId: Long): BidNoticeResultDetailTargetSnapshotResult
}

data class BidNoticeResultDetailTargetSnapshotResult(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val selectedTargetCount: Int,
    val duplicate: Boolean,
)

fun interface BidNoticeResultUnresolvedTargetQueryUseCase {
    fun find(
        collectionRunId: Long,
        afterTargetId: Long?,
        limit: Int,
    ): BidNoticeResultUnresolvedTargetsResult
}

data class BidNoticeResultUnresolvedTargetsResult(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val targets: List<BidNoticeResultUnresolvedTarget>,
    val nextAfterTargetId: Long?,
    val hasNext: Boolean,
)

data class BidNoticeResultUnresolvedTarget(
    val targetId: Long,
    val targetBinding: BidNoticeResultTargetBinding,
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

fun interface BidNoticeResultTargetFailureReportUseCase {
    fun report(command: BidNoticeResultTargetFailureReportCommand): BidNoticeResultTargetFailureReportResult
}

data class BidNoticeResultTargetFailureReportCommand(
    val targetId: Long,
    val collectionRunId: Long,
    val sourceOperation: BidNoticeResultSourceOperation,
    val businessType: BidType,
    val directRequestKey: String,
    val failedPageNo: Int,
    val errorType: BidNoticeResultExternalFailureType,
    val errorCode: String,
    val retryable: Boolean,
    val failedAt: OffsetDateTime,
)

data class BidNoticeResultTargetFailureReportResult(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val targetId: Long,
    val outcome: String,
    val failureEventId: Long,
    val duplicate: Boolean,
)
