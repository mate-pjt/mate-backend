package kr.co.mate.mate_api.application.port.out.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.query.BidNoticeBaseAmountCollectionTargetReadQuery
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetReadResult

fun interface BidNoticeBaseAmountCollectionTargetPort {
    fun refreshAndFindTargets(query: BidNoticeBaseAmountCollectionTargetReadQuery): BidNoticeBaseAmountCollectionTargetReadResult
}
