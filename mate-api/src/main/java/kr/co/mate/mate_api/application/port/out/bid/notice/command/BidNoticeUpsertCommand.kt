package kr.co.mate.mate_api.application.port.out.bid.notice.command

import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.common.vo.Money
import java.math.BigDecimal
import java.time.LocalDateTime

data class BidNoticeUpsertCommand(
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val noticeName: String,
    val bidType: BidType = BidType.CONSTRUCTION,
    val status: BidNoticeStatus = BidNoticeStatus.NORMAL,
    val bidBeginDate: LocalDateTime? = null,
    val bidEndDate: LocalDateTime? = null,
    val openDate: LocalDateTime? = null,
    val orderAgencyName: String? = null,
    val demandAgencyName: String? = null,
    val orderingRegionId: Long? = null,
    val orderingRegionName: String? = null,
    val budgetAmount: Money? = Money.ZERO,
    val estimatedPrice: Money? = null,
    val basePrice: Money? = null,
    val contractMethod: ContractMethod? = null,
    val successfulBidMethod: String? = null,
    val lowerBoundRate: BigDecimal? = null,
    val isHasAValue: Boolean = false,
    val pureConstructionCost: Money? = null,
    val isLocalRestricted: Boolean = false,
    val isIndustryRestricted: Boolean = false,
    val isSiteExplanationRequired: Boolean = false,
    val isJointVentureMandatory: Boolean = false,
    val isPqRequired: Boolean = false,
    val isPerformanceRecordRequired: Boolean = false,
    val isCrossMarketAllowed: Boolean = false,
    val isDetailedBid: Boolean = false,
    val bidMethod: String? = null,
    val jointVentureMethod: String? = null,
    val noticeUrl: String? = null,
) {
    val key: BidNoticeSourceKey
        get() = BidNoticeSourceKey(bidNtceNo, bidNtceOrd)
}
