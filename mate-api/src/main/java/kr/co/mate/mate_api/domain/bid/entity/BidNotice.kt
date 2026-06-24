package kr.co.mate.mate_api.domain.bid.entity

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.common.vo.Money
import java.math.BigDecimal
import java.time.LocalDateTime

class BidNotice(
    val bidNtceNo: String,
    bidNtceOrd: String,
    noticeName: String,
    bidType: BidType = BidType.CONSTRUCTION,
    status: BidNoticeStatus = BidNoticeStatus.NORMAL,
    bidBeginDate: LocalDateTime? = null,
    bidEndDate: LocalDateTime? = null,
    openDate: LocalDateTime? = null,
    orderAgencyName: String? = null,
    demandAgencyName: String? = null,
    orderingRegion: Region? = null,
    orderingRegionName: String? = null,
    budgetAmount: Money? = Money.ZERO,
    estimatedPrice: Money? = null,
    basePrice: Money? = null,
    contractMethod: ContractMethod? = null,
    successfulBidMethod: String? = null,
    lowerBoundRate: BigDecimal? = null,
    isHasAValue: Boolean = false,
    pureConstructionCost: Money? = null,
    isLocalRestricted: Boolean = false,
    isIndustryRestricted: Boolean = false,
    isSiteExplanationRequired: Boolean = false,
    isJointVentureMandatory: Boolean = false,
    isPqRequired: Boolean = false,
    isPerformanceRecordRequired: Boolean = false,
    isCrossMarketAllowed: Boolean = false,
    isDetailedBid: Boolean = false,
    bidMethod: String? = null,
    jointVentureMethod: String? = null,
    noticeUrl: String? = null,
) {
    var bidNtceOrd: String = bidNtceOrd
        protected set

    var noticeName: String = noticeName
        protected set

    var bidType: BidType = bidType
        protected set

    var status: BidNoticeStatus = status
        protected set

    var bidBeginDate: LocalDateTime? = bidBeginDate
        protected set

    var bidEndDate: LocalDateTime? = bidEndDate
        protected set

    var openDate: LocalDateTime? = openDate
        protected set

    var orderAgencyName: String? = orderAgencyName
        protected set

    var demandAgencyName: String? = demandAgencyName
        protected set

    var orderingRegion: Region? = orderingRegion
        protected set

    var orderingRegionName: String? = orderingRegionName
        protected set

    var budgetAmount: Money? = budgetAmount
        protected set

    var estimatedPrice: Money? = estimatedPrice
        protected set

    var basePrice: Money? = basePrice
        protected set

    var contractMethod: ContractMethod? = contractMethod
        protected set

    var successfulBidMethod: String? = successfulBidMethod
        protected set

    var lowerBoundRate: BigDecimal? = lowerBoundRate
        protected set

    var isHasAValue: Boolean = isHasAValue
        protected set

    var pureConstructionCost: Money? = pureConstructionCost
        protected set

    var isLocalRestricted: Boolean = isLocalRestricted
        protected set

    var isIndustryRestricted: Boolean = isIndustryRestricted
        protected set

    var isSiteExplanationRequired: Boolean = isSiteExplanationRequired
        protected set

    var isJointVentureMandatory: Boolean = isJointVentureMandatory
        protected set

    var isPqRequired: Boolean = isPqRequired
        protected set

    var isPerformanceRecordRequired: Boolean = isPerformanceRecordRequired
        protected set

    var isCrossMarketAllowed: Boolean = isCrossMarketAllowed
        protected set

    var isDetailedBid: Boolean = isDetailedBid
        protected set

    var bidMethod: String? = bidMethod
        protected set

    var jointVentureMethod: String? = jointVentureMethod
        protected set

    var noticeUrl: String? = noticeUrl
        protected set

    fun update(updated: BidNotice) {
        // Kotlin의 run/apply 활용보다는 명시적 할당이 명확함
        this.bidNtceOrd = updated.bidNtceOrd
        this.noticeName = updated.noticeName
        this.bidType = updated.bidType
        this.status = updated.status
        this.bidBeginDate = updated.bidBeginDate
        this.bidEndDate = updated.bidEndDate
        this.openDate = updated.openDate
        this.orderAgencyName = updated.orderAgencyName
        this.demandAgencyName = updated.demandAgencyName
        this.orderingRegionName = updated.orderingRegionName
        this.budgetAmount = updated.budgetAmount
        this.estimatedPrice = updated.estimatedPrice
        this.basePrice = updated.basePrice
        this.contractMethod = updated.contractMethod
        this.successfulBidMethod = updated.successfulBidMethod
        this.lowerBoundRate = updated.lowerBoundRate
        this.isHasAValue = updated.isHasAValue
        this.pureConstructionCost = updated.pureConstructionCost
        this.isLocalRestricted = updated.isLocalRestricted
        this.isIndustryRestricted = updated.isIndustryRestricted
        this.isSiteExplanationRequired = updated.isSiteExplanationRequired
        this.isJointVentureMandatory = updated.isJointVentureMandatory
        this.isPqRequired = updated.isPqRequired
        this.isPerformanceRecordRequired = updated.isPerformanceRecordRequired
        this.isCrossMarketAllowed = updated.isCrossMarketAllowed
        this.isDetailedBid = updated.isDetailedBid
        this.bidMethod = updated.bidMethod
        this.jointVentureMethod = updated.jointVentureMethod
        this.noticeUrl = updated.noticeUrl
    }
}
