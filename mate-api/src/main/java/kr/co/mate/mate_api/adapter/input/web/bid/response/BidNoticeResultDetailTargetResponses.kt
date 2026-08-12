package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultDetailTargetSnapshotResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultTargetFailureReportResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultUnresolvedTarget
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultUnresolvedTargetsResult
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetBinding
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation

data class BidNoticeResultDetailTargetSnapshotResponse(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val selectedTargetCount: Int,
    val duplicate: Boolean,
)

data class BidNoticeResultUnresolvedTargetsResponse(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val targets: List<BidNoticeResultUnresolvedTargetResponse>,
    val nextAfterTargetId: Long?,
    val hasNext: Boolean,
)

data class BidNoticeResultUnresolvedTargetResponse(
    val targetId: Long,
    val targetBinding: BidNoticeResultTargetBinding,
    val sourceOperation: BidNoticeResultSourceOperation,
    val businessType: BidType,
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val bidResultId: Long?,
    val bidClsfcNo: String?,
    val rbidNo: String?,
    val directRequestKey: String,
)

data class BidNoticeResultTargetFailureResponse(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val targetId: Long,
    val outcome: String,
    val failureEventId: Long,
    val duplicate: Boolean,
)

fun BidNoticeResultDetailTargetSnapshotResult.toResponse() =
    BidNoticeResultDetailTargetSnapshotResponse(collectionRunId, operation, selectedTargetCount, duplicate)

fun BidNoticeResultUnresolvedTargetsResult.toResponse() =
    BidNoticeResultUnresolvedTargetsResponse(
        collectionRunId,
        operation,
        targets.map(BidNoticeResultUnresolvedTarget::toResponse),
        nextAfterTargetId,
        hasNext,
    )

private fun BidNoticeResultUnresolvedTarget.toResponse() =
    BidNoticeResultUnresolvedTargetResponse(
        targetId,
        targetBinding,
        sourceOperation,
        businessType,
        bidNoticeId,
        bidNoticeNo,
        bidNoticeOrder,
        bidResultId,
        bidClassificationNo,
        rebidNo,
        directRequestKey,
    )

fun BidNoticeResultTargetFailureReportResult.toResponse() =
    BidNoticeResultTargetFailureResponse(collectionRunId, operation, targetId, outcome, failureEventId, duplicate)
