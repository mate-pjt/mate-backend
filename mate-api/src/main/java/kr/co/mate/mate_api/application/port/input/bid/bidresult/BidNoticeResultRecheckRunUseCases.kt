package kr.co.mate.mate_api.application.port.input.bid.bidresult

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPhase
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import java.time.OffsetDateTime

/** due 낙찰결과 재확인 상태를 immutable Collection Run snapshot으로 확정한다. */
fun interface BidNoticeResultRecheckRunCreateUseCase {
    fun create(command: BidNoticeResultRecheckRunCreateCommand): BidNoticeResultRecheckRunCreateResult
}

data class BidNoticeResultRecheckRunCreateCommand(
    val collectionRunKey: String,
    val windowStart: OffsetDateTime,
    val windowEnd: OffsetDateTime,
    val limit: Int,
)

data class BidNoticeResultRecheckRunCreateResult(
    val collectionRunId: Long,
    val collectionRunKey: String,
    val operation: NaraCollectionRunOperation,
    val runStatus: NaraCollectionRunStatus,
    val operationStatus: NaraCollectionRunOperationStatus,
    val selectedTargetCount: Int,
    val selectedRecheckStateCount: Int,
    val targets: List<BidNoticeResultRecheckRunTarget>,
    val duplicate: Boolean,
)

data class BidNoticeResultRecheckRunTarget(
    val targetId: Long,
    val bidNoticeId: Long,
    val bidNoticeNo: String,
    val bidNoticeOrder: String,
    val businessType: BidType,
    val sourceOperation: BidNoticeResultSourceOperation,
    val phase: BidNoticeResultRecheckPhase,
    val baseOpenAt: OffsetDateTime?,
    val nextCheckAt: OffsetDateTime,
    val requestKey: String,
)
