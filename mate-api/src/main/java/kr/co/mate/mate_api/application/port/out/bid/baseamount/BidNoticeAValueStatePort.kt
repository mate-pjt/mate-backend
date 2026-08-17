package kr.co.mate.mate_api.application.port.out.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueComponentSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueStateSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueComponentKey
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueComponentState
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueState

/** 정규화 transaction에서 A 상태와 구성항목의 잠금·저장을 담당하는 output port다. */
interface BidNoticeAValueStatePort {
    /** 공고 ID 순서로 A 상태를 잠그고 모든 대상 상태를 domain 값으로 반환한다. */
    fun lockAll(bidNoticeIds: Collection<Long>): Map<Long, BidNoticeAValueState>

    /** 잠근 A 상태 아래의 기존 구성항목을 한 번에 잠그고 최신성 판정 값으로 반환한다. */
    fun lockComponents(aValueIds: Collection<Long>): Map<BidNoticeAValueComponentKey, BidNoticeAValueComponentState>

    /** application이 결정한 A 상태와 lifecycle을 한 행에 저장한다. */
    fun saveState(command: BidNoticeAValueStateSaveCommand)

    /** NOT_APPLICABLE 전환 시 해당 A 상태의 구성항목을 모두 제거한다. */
    fun deleteComponents(aValueId: Long)

    /** application freshness 판정에서 APPLY된 구성항목을 한 행으로 upsert한다. */
    fun upsertComponent(command: BidNoticeAValueComponentSaveCommand)
}
