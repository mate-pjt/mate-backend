package kr.co.mate.mate_api.application.port.out.bid.bidresult

import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import java.time.OffsetDateTime

/** 쓰기 없는 BID_RESULT 단계 snapshot을 조회한다. */
interface BidNoticeResultReadinessPort {
    fun findSnapshot(collectionRunId: Long): BidNoticeResultOperationSnapshot
}

/** Collection Run과 operation lock을 획득한 complete/failure transaction에 BID_RESULT 확정을 위임한다. */
interface BidNoticeResultOperationCompletionPort {
    fun completeAfterOperationLock(
        collectionRunId: Long,
        completedAt: OffsetDateTime,
    ): BidNoticeResultCompletionRecord

    fun readTerminalCompletion(
        collectionRunId: Long,
        operationStatus: NaraCollectionRunOperationStatus,
        totalCount: Long,
        fetchedCount: Long,
        sourcePayloadCount: Long,
    ): BidNoticeResultCompletionRecord

    fun releaseReservationsAfterFailure(
        collectionRunId: Long,
        failedAt: OffsetDateTime,
    )

    fun validateTerminalReservationsReleased(collectionRunId: Long)
}

/** 실제 적용된 최신 공고를 개찰 결과 discovery state와 같은 transaction에서 동기화한다. */
interface BidNoticeResultRecheckLifecyclePort {
    fun synchronizeAppliedNotices(
        commands: List<BidNoticeUpsertCommand>,
        synchronizedAt: OffsetDateTime,
    )
}

data class BidNoticeResultOperationSnapshot(
    val recheckMarkerSelectedTargetCount: Long?,
    val detailMarkerSelectedTargetCount: Long?,
    val summary: BidNoticeResultPhaseSnapshot,
    val detail: BidNoticeResultPhaseSnapshot,
    val totalPayloads: BidNoticeResultPayloadSummary,
    val itemCount: Long,
    val failedItemCount: Long,
    val durableBusinessEvidenceCount: Long,
    val failureEvidenceCount: Long,
    val targetlessWindowPayloadCount: Long,
    val expectedPageInvariantViolationCount: Long,
)

data class BidNoticeResultPhaseSnapshot(
    val targets: BidNoticeResultTargetOutcomeSummary,
    val payloads: BidNoticeResultPayloadSummary,
)

data class BidNoticeResultTargetOutcomeSummary(
    val selectedTargetCount: Long,
    val pendingTargetCount: Long,
    val sourcePayloadReceivedTargetCount: Long,
    val noDataTargetCount: Long,
    val externalCallFailedTargetCount: Long,
    val noticeDeletedTargetCount: Long,
) {
    val terminalTargetCount: Long
        get() =
            sourcePayloadReceivedTargetCount +
                noDataTargetCount +
                externalCallFailedTargetCount +
                noticeDeletedTargetCount
}

data class BidNoticeResultPayloadSummary(
    val sourcePayloadCount: Long,
    val pendingPayloadCount: Long,
    val processedPayloadCount: Long,
    val partiallyProcessedPayloadCount: Long,
    val failedPayloadCount: Long,
) {
    val terminalPayloadCount: Long
        get() = processedPayloadCount + partiallyProcessedPayloadCount + failedPayloadCount
}

data class BidNoticeResultCompletionRecord(
    val operationStatus: NaraCollectionRunOperationStatus,
    val totalCount: Long,
    val fetchedCount: Long,
    val sourcePayloadCount: Long,
    val failedItemCount: Long,
    val snapshot: BidNoticeResultOperationSnapshot,
)
