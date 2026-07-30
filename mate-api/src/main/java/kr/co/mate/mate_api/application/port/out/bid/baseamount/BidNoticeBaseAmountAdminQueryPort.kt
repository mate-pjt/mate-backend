package kr.co.mate.mate_api.application.port.out.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminPageQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminPageQuery
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionFailureHistoryReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetAdminPageReadResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetAdminReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionAdminDetailReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionAdminPageReadResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType

interface BidNoticeBaseAmountCollectionTargetAdminQueryPort {
    fun findPage(query: BidNoticeBaseAmountCollectionTargetAdminPageQuery): BidNoticeBaseAmountCollectionTargetAdminPageReadResult

    fun findTarget(
        bidNoticeId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
    ): BidNoticeBaseAmountCollectionTargetAdminReadModel?

    fun findRecentFailures(
        bidNoticeId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
        limit: Int,
    ): List<BidNoticeBaseAmountCollectionFailureHistoryReadModel>
}

interface BidNoticeBaseAmountManualCollectionAdminQueryPort {
    fun findPage(query: BidNoticeBaseAmountManualCollectionAdminPageQuery): BidNoticeBaseAmountManualCollectionAdminPageReadResult

    fun findDetail(requestId: Long): BidNoticeBaseAmountManualCollectionAdminDetailReadModel?
}
