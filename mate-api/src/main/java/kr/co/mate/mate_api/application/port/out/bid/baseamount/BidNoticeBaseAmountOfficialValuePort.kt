package kr.co.mate.mate_api.application.port.out.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountClassificationReconcileCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountOfficialValueSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountOfficialValueSaveOutcome
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountOfficialValue
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountOfficialValueKey

/** NOTICE/CLASSIFICATION 공식 값의 잠금·저장과 분류 활성 상태 반영을 담당하는 output port다. */
interface BidNoticeBaseAmountOfficialValuePort {
    /** 공고별 활성 NOTICE 공식 값을 조회한다. */
    fun findNoticeValues(bidNoticeIds: Collection<Long>): Map<Long, BidNoticeBaseAmountOfficialValue>

    /** state 잠금 뒤 공고·identity 순서로 삭제 이력을 포함한 공식 값을 잠근다. */
    fun lockValues(bidNoticeIds: Collection<Long>): Map<BidNoticeBaseAmountOfficialValueKey, BidNoticeBaseAmountOfficialValue>

    /** 이미 잠근 값에 sourceInputAt freshness와 application의 classification membership 결정을 적용한다. */
    fun saveValue(
        command: BidNoticeBaseAmountOfficialValueSaveCommand,
        current: BidNoticeBaseAmountOfficialValue?,
    ): BidNoticeBaseAmountOfficialValueSaveOutcome

    /** complete snapshot에서 관찰되지 않은 해당 공고의 활성 CLASSIFICATION만 soft-delete한다. */
    fun reconcileClassifications(command: BidNoticeBaseAmountClassificationReconcileCommand)
}
