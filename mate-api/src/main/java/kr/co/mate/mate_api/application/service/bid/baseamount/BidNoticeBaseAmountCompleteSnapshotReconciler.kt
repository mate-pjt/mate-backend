package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionStatePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountOfficialValuePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountClassificationReconcileCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCompleteSnapshotSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountCollectionState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** complete BID_NOTICE의 관찰 집합과 fetchedAt 증거만으로 whole-set 활성 상태를 조정한다. */
@Component
class BidNoticeBaseAmountCompleteSnapshotReconciler(
    private val officialValuePort: BidNoticeBaseAmountOfficialValuePort,
    private val collectionStatePort: BidNoticeBaseAmountCollectionStatePort,
) {
    /** 최신 complete snapshot만 반영하고 정상 0건은 값 변경 없이 evidence만 저장한다. */
    fun reconcile(
        command: BidNoticeBaseAmountNormalizeCommand,
        state: BidNoticeBaseAmountCollectionState,
    ): Boolean {
        val snapshot = command.completeSnapshot ?: return false
        validate(command, snapshot.sourcePayloadId)
        if (state.lastCompleteSnapshotAt?.let { !snapshot.fetchedAt.isAfter(it) } == true) return false
        if (snapshot.normalItemCount > 0 && command.businessType != BidType.CONSTRUCTION) {
            officialValuePort.reconcileClassifications(
                BidNoticeBaseAmountClassificationReconcileCommand(
                    bidNoticeId = state.bidNoticeId,
                    observedIdentities = snapshot.observedIdentities,
                    reconciledAt = command.normalizedAt,
                ),
            )
        }
        return collectionStatePort.saveCompleteSnapshot(
            BidNoticeBaseAmountCompleteSnapshotSaveCommand(
                stateId = state.id,
                sourcePayloadId = snapshot.sourcePayloadId,
                sourcePayloadFetchedAt = snapshot.fetchedAt,
                updatedAt = command.normalizedAt,
            ),
        )
    }

    /** complete evidence의 원문·시각·identity scope가 현재 command와 같은지 검증한다. */
    private fun validate(
        command: BidNoticeBaseAmountNormalizeCommand,
        snapshotSourcePayloadId: Long,
    ) {
        val snapshot = requireNotNull(command.completeSnapshot)
        if (snapshotSourcePayloadId != command.sourcePayloadId || !snapshot.fetchedAt.isEqual(command.sourcePayloadFetchedAt)) {
            invariantError("complete snapshot evidence가 정규화 원문과 일치하지 않습니다.")
        }
        val expectedScope =
            if (command.businessType ==
                BidType.CONSTRUCTION
            ) {
                BidNoticeBaseAmountScope.NOTICE
            } else {
                BidNoticeBaseAmountScope.CLASSIFICATION
            }
        if (snapshot.observedIdentities.any { it.scope != expectedScope }) {
            invariantError("complete snapshot 관찰 identity가 업무 유형과 일치하지 않습니다.")
        }
    }

    private fun invariantError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
