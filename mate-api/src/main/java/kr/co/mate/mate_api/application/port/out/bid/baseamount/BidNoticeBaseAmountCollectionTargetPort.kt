package kr.co.mate.mate_api.application.port.out.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.query.BidNoticeBaseAmountCollectionTargetReadQuery
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetReadResult

fun interface BidNoticeBaseAmountCollectionTargetPort {
    /** 만료 상태를 정리하고 후보 상태 행을 잠근 뒤 자동 Run 대상을 재검증한다. */
    fun refreshLockAndFindTargets(query: BidNoticeBaseAmountCollectionTargetReadQuery): BidNoticeBaseAmountCollectionTargetReadResult
}
