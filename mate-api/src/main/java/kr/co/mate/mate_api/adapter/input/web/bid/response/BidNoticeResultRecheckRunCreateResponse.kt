package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultRecheckRunCreateResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultRecheckRunTarget
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPhase
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import java.time.OffsetDateTime

data class BidNoticeResultRecheckRunCreateResponse(
    val collectionRunId: Long,
    val collectionRunKey: String,
    val operation: NaraCollectionRunOperation,
    val runStatus: NaraCollectionRunStatus,
    val operationStatus: NaraCollectionRunOperationStatus,
    val selectedTargetCount: Int,
    val selectedRecheckStateCount: Int,
    val targets: List<BidNoticeResultRecheckRunTargetResponse>,
    val duplicate: Boolean,
)

data class BidNoticeResultRecheckRunTargetResponse(
    val targetId: Long,
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val businessType: BidType,
    val sourceOperation: BidNoticeResultSourceOperation,
    val phase: BidNoticeResultRecheckPhase,
    val baseOpenAt: OffsetDateTime?,
    val nextCheckAt: OffsetDateTime,
    val requestKey: String,
)

fun BidNoticeResultRecheckRunCreateResult.toResponse() =
    BidNoticeResultRecheckRunCreateResponse(
        collectionRunId,
        collectionRunKey,
        operation,
        runStatus,
        operationStatus,
        selectedTargetCount,
        selectedRecheckStateCount,
        targets.map(BidNoticeResultRecheckRunTarget::toResponse),
        duplicate,
    )

private fun BidNoticeResultRecheckRunTarget.toResponse() =
    BidNoticeResultRecheckRunTargetResponse(
        targetId,
        bidNoticeId,
        bidNoticeNo,
        bidNoticeOrder,
        businessType,
        sourceOperation,
        phase,
        baseOpenAt,
        nextCheckAt,
        requestKey,
    )
