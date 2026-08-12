package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultOperationSnapshot
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** Readiness와 complete가 공유하는 BID_RESULT 단계·완료 상태 규칙이다. */
@Component
class BidNoticeResultStagePolicy {
    fun evaluate(snapshot: BidNoticeResultOperationSnapshot): BidNoticeResultStageDecision {
        validate(snapshot)
        val detailFinalized = snapshot.detailMarkerSelectedTargetCount != null
        val summaryWorkloadExists =
            snapshot.recheckMarkerSelectedTargetCount != null ||
                snapshot.summary.targets.selectedTargetCount > 0 ||
                snapshot.summary.payloads.sourcePayloadCount > 0
        val summaryTerminal =
            snapshot.summary.targets.pendingTargetCount == 0L &&
                snapshot.summary.payloads.pendingPayloadCount == 0L
        val readyToFinalize = !detailFinalized && summaryWorkloadExists && summaryTerminal
        val readyToComplete =
            detailFinalized &&
                snapshot.summary.targets.pendingTargetCount == 0L &&
                snapshot.detail.targets.pendingTargetCount == 0L &&
                snapshot.totalPayloads.pendingPayloadCount == 0L &&
                snapshot.expectedPageInvariantViolationCount == 0L
        return BidNoticeResultStageDecision(readyToFinalize, detailFinalized, readyToComplete)
    }

    fun completionStatus(snapshot: BidNoticeResultOperationSnapshot): NaraCollectionRunOperationStatus {
        val decision = evaluate(snapshot)
        if (!decision.readyToComplete) conflict("BID_RESULT operation이 아직 완료 가능한 상태가 아닙니다.")
        return when {
            snapshot.failureEvidenceCount == 0L -> NaraCollectionRunOperationStatus.COMPLETED
            snapshot.durableBusinessEvidenceCount > 0L -> NaraCollectionRunOperationStatus.PARTIALLY_FAILED
            else -> NaraCollectionRunOperationStatus.FAILED
        }
    }

    private fun validate(snapshot: BidNoticeResultOperationSnapshot) {
        val counts =
            listOf(
                snapshot.itemCount,
                snapshot.failedItemCount,
                snapshot.durableBusinessEvidenceCount,
                snapshot.failureEvidenceCount,
                snapshot.targetlessWindowPayloadCount,
                snapshot.expectedPageInvariantViolationCount,
            ) + snapshot.summary.counts() + snapshot.detail.counts() + snapshot.totalPayloads.counts()
        if (counts.any { it < 0 }) internalError("BID_RESULT readiness 집계에 음수 값이 있습니다. snapshot=$snapshot")
        validatePhase(snapshot.summary.targets, snapshot.summary.payloads, "SUMMARY")
        validatePhase(snapshot.detail.targets, snapshot.detail.payloads, "DETAIL")
        if (snapshot.totalPayloads.sourcePayloadCount !=
            snapshot.summary.payloads.sourcePayloadCount + snapshot.detail.payloads.sourcePayloadCount
        ) {
            internalError("BID_RESULT 단계별 Job 수 합계가 전체 Job 수와 일치하지 않습니다. snapshot=$snapshot")
        }
        if (snapshot.failedItemCount > snapshot.itemCount) {
            internalError("BID_RESULT 실패 item 수가 전체 item 수보다 큽니다. snapshot=$snapshot")
        }
        snapshot.recheckMarkerSelectedTargetCount?.let { selected ->
            if (selected != snapshot.summary.targets.selectedTargetCount) {
                internalError("BID_RESULT recheck marker와 SUMMARY target 수가 일치하지 않습니다. snapshot=$snapshot")
            }
        }
        snapshot.detailMarkerSelectedTargetCount?.let { selected ->
            if (selected != snapshot.detail.targets.selectedTargetCount) {
                internalError("BID_RESULT detail marker와 DETAIL target 수가 일치하지 않습니다. snapshot=$snapshot")
            }
        }
    }

    private fun validatePhase(
        targets: kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultTargetOutcomeSummary,
        payloads: kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPayloadSummary,
        label: String,
    ) {
        if (targets.selectedTargetCount != targets.pendingTargetCount + targets.terminalTargetCount) {
            internalError("BID_RESULT $label target outcome 합계가 선택 수와 일치하지 않습니다. targets=$targets")
        }
        if (payloads.sourcePayloadCount != payloads.pendingPayloadCount + payloads.terminalPayloadCount) {
            internalError("BID_RESULT $label Job 상태 합계가 전체 수와 일치하지 않습니다. payloads=$payloads")
        }
    }

    private fun kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPhaseSnapshot.counts(): List<Long> =
        targets.counts() + payloads.counts()

    private fun kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultTargetOutcomeSummary.counts(): List<Long> =
        listOf(
            selectedTargetCount,
            pendingTargetCount,
            sourcePayloadReceivedTargetCount,
            noDataTargetCount,
            externalCallFailedTargetCount,
            noticeDeletedTargetCount,
        )

    private fun kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPayloadSummary.counts(): List<Long> =
        listOf(
            sourcePayloadCount,
            pendingPayloadCount,
            processedPayloadCount,
            partiallyProcessedPayloadCount,
            failedPayloadCount,
        )

    private fun conflict(message: String): Nothing = throw MateException(GlobalErrorCode.RESOURCE_CONFLICT, message)

    private fun internalError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

data class BidNoticeResultStageDecision(
    val readyToFinalizeDetailTargets: Boolean,
    val detailTargetsFinalized: Boolean,
    val readyToComplete: Boolean,
)
