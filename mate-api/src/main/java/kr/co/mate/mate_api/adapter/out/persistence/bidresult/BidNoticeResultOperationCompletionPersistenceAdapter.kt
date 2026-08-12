package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultCompletionRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultOperationCompletionPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultOperationSnapshot
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultReadinessPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultTargetOutcomeSummary
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStagePolicy
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** Run과 operation lock 이후 BID_RESULT 완료 저장 협력 객체들을 한 transaction에서 조립한다. */
@Repository
class BidNoticeResultOperationCompletionPersistenceAdapter(
    private val readinessPort: BidNoticeResultReadinessPort,
    private val stagePolicy: BidNoticeResultStagePolicy,
    private val completionStore: BidNoticeResultCompletionStore,
    private val recheckCoordinator: BidNoticeResultRecheckCompletionCoordinator,
) : BidNoticeResultOperationCompletionPort {
    override fun completeAfterOperationLock(
        collectionRunId: Long,
        completedAt: OffsetDateTime,
    ): BidNoticeResultCompletionRecord {
        val reservations = completionStore.lockForCompletion(collectionRunId, completedAt)
        val snapshot = readinessPort.findSnapshot(collectionRunId)
        val operationStatus = stagePolicy.completionStatus(snapshot)
        recheckCoordinator.apply(collectionRunId, reservations, completedAt)
        completionStore.releaseReservations(reservations, completedAt)
        return completionRecord(operationStatus, snapshot)
    }

    override fun readTerminalCompletion(
        collectionRunId: Long,
        operationStatus: NaraCollectionRunOperationStatus,
        totalCount: Long,
        fetchedCount: Long,
        sourcePayloadCount: Long,
    ): BidNoticeResultCompletionRecord {
        completionStore.validateReservationsReleased(collectionRunId)
        val snapshot = readinessPort.findSnapshot(collectionRunId)
        return BidNoticeResultCompletionRecord(
            operationStatus = operationStatus,
            totalCount = totalCount,
            fetchedCount = fetchedCount,
            sourcePayloadCount = sourcePayloadCount,
            failedItemCount = snapshot.failedItemCount,
            snapshot = snapshot,
        )
    }

    override fun releaseReservationsAfterFailure(
        collectionRunId: Long,
        failedAt: OffsetDateTime,
    ) {
        val reservations = completionStore.lockReservations(collectionRunId)
        completionStore.releaseReservations(reservations, failedAt)
    }

    override fun validateTerminalReservationsReleased(collectionRunId: Long) {
        completionStore.validateReservationsReleased(collectionRunId)
    }

    private fun completionRecord(
        status: NaraCollectionRunOperationStatus,
        snapshot: BidNoticeResultOperationSnapshot,
    ): BidNoticeResultCompletionRecord {
        val totalCount =
            snapshot.summary.targets.selectedTargetCount +
                snapshot.detail.targets.selectedTargetCount +
                snapshot.targetlessWindowPayloadCount
        val fetchedCount =
            snapshot.summary.targets.resolvedWithoutExternalFailureCount +
                snapshot.detail.targets.resolvedWithoutExternalFailureCount +
                snapshot.targetlessWindowPayloadCount
        return BidNoticeResultCompletionRecord(
            operationStatus = status,
            totalCount = totalCount,
            fetchedCount = fetchedCount,
            sourcePayloadCount = snapshot.totalPayloads.sourcePayloadCount,
            failedItemCount = snapshot.failedItemCount,
            snapshot = snapshot,
        )
    }

    private val BidNoticeResultTargetOutcomeSummary.resolvedWithoutExternalFailureCount: Long
        get() = sourcePayloadReceivedTargetCount + noDataTargetCount + noticeDeletedTargetCount
}
