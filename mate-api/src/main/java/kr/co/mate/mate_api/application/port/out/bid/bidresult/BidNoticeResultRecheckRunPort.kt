package kr.co.mate.mate_api.application.port.out.bid.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultRecheckSnapshotInsertCommand
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPhase
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import java.time.OffsetDateTime

/** due state 선정, reservation과 immutable Run snapshot 저장을 담당한다. */
interface BidNoticeResultRecheckRunPort {
    fun findRunByKey(collectionRunKey: String): BidNoticeResultRecheckRunRecord?

    fun lockAndFindDueGroups(
        currentAt: OffsetDateTime,
        limit: Int,
    ): List<BidNoticeResultDueGroup>

    fun insertSnapshot(command: BidNoticeResultRecheckSnapshotInsertCommand): List<BidNoticeResultRecheckTargetRecord>
}

data class BidNoticeResultDueGroup(
    val bidNoticeId: Long,
    val bidNoticeNo: String,
    val bidNoticeOrder: String,
    val businessType: BidType,
    val phase: BidNoticeResultRecheckPhase,
    val selectedNextCheckAt: OffsetDateTime,
    val selectedBaseOpenAt: OffsetDateTime?,
    val states: List<BidNoticeResultDueState>,
    val activeBidResultIds: List<Long>,
)

data class BidNoticeResultDueState(
    val id: Long,
    val phase: BidNoticeResultRecheckPhase,
    val nextCheckAt: OffsetDateTime,
    val baseOpenAt: OffsetDateTime?,
)

data class BidNoticeResultRecheckRunRecord(
    val collectionRunId: Long,
    val collectionRunKey: String,
    val collectionMode: NaraCollectionMode,
    val windowStart: OffsetDateTime,
    val windowEnd: OffsetDateTime,
    val runStatus: NaraCollectionRunStatus,
    val deletedAt: OffsetDateTime?,
    val operationStatus: NaraCollectionRunOperationStatus?,
    val operationCount: Int,
    val requestedLimit: Int?,
    val selectedTargetCount: Int?,
    val selectedRecheckStateCount: Int?,
    val targets: List<BidNoticeResultRecheckTargetRecord>,
)

data class BidNoticeResultRecheckTargetRecord(
    val targetId: Long,
    val collectionRunId: Long,
    val bidNoticeId: Long,
    val bidNoticeNo: String,
    val bidNoticeOrder: String,
    val businessType: BidType,
    val sourceOperation: BidNoticeResultSourceOperation,
    val phase: BidNoticeResultRecheckPhase,
    val selectedBaseOpenAt: OffsetDateTime?,
    val selectedNextCheckAt: OffsetDateTime,
    val requestKey: String,
    val reservedStateCount: Int,
)
