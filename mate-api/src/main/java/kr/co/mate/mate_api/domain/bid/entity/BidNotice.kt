package kr.co.mate.mate_api.domain.bid.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.vo.Money
import kr.co.mate.mate_api.global.common.BaseEntity
import org.hibernate.annotations.SQLRestriction
import java.math.BigDecimal
import java.time.LocalDateTime

@Entity
@Table(name = "bid_notices")
@SQLRestriction("deleted_at IS NULL")
class BidNotice(
    @Column(name = "bid_ntce_no", length = 20, nullable = false)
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
) : BaseEntity() {
    @Column(name = "bid_ntce_ord", length = 10, nullable = false)
    var bidNtceOrd: String = bidNtceOrd
        protected set

    @Column(name = "notice_name", length = 500, nullable = false)
    var noticeName: String = noticeName
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "bid_type", length = 20, nullable = false)
    var bidType: BidType = bidType
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    var status: BidNoticeStatus = status
        protected set

    @Column(name = "bid_begin_date")
    var bidBeginDate: LocalDateTime? = bidBeginDate
        protected set

    @Column(name = "bid_end_date")
    var bidEndDate: LocalDateTime? = bidEndDate
        protected set

    @Column(name = "open_date")
    var openDate: LocalDateTime? = openDate
        protected set

    @Column(name = "order_agency_name", length = 100)
    var orderAgencyName: String? = orderAgencyName
        protected set

    @Column(name = "demand_agency_name", length = 100)
    var demandAgencyName: String? = demandAgencyName
        protected set

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ordering_region_id")
    var orderingRegion: Region? = orderingRegion
        protected set

    @Column(name = "ordering_region_name", length = 100)
    var orderingRegionName: String? = orderingRegionName
        protected set

    @Column(name = "budget_amount")
    var budgetAmount: Money? = budgetAmount
        protected set

    @Column(name = "estimated_price")
    var estimatedPrice: Money? = estimatedPrice
        protected set

    @Column(name = "base_price")
    var basePrice: Money? = basePrice
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "contract_method", length = 30)
    var contractMethod: ContractMethod? = contractMethod
        protected set

    @Column(name = "successful_bid_method", length = 100)
    var successfulBidMethod: String? = successfulBidMethod
        protected set

    @Column(name = "lower_bound_rate", precision = 5, scale = 3)
    var lowerBoundRate: BigDecimal? = lowerBoundRate
        protected set

    @Column(name = "has_a_value", nullable = false)
    var isHasAValue: Boolean = isHasAValue
        protected set

    @Column(name = "pure_construction_cost")
    var pureConstructionCost: Money? = pureConstructionCost
        protected set

    @Column(name = "is_local_restricted", nullable = false)
    var isLocalRestricted: Boolean = isLocalRestricted
        protected set

    @Column(name = "is_industry_restricted", nullable = false)
    var isIndustryRestricted: Boolean = isIndustryRestricted
        protected set

    @Column(name = "is_site_explanation_required", nullable = false)
    var isSiteExplanationRequired: Boolean = isSiteExplanationRequired
        protected set

    @Column(name = "is_joint_venture_mandatory", nullable = false)
    var isJointVentureMandatory: Boolean = isJointVentureMandatory
        protected set

    @Column(name = "is_pq_required", nullable = false)
    var isPqRequired: Boolean = isPqRequired
        protected set

    @Column(name = "is_performance_record_required", nullable = false)
    var isPerformanceRecordRequired: Boolean = isPerformanceRecordRequired
        protected set

    @Column(name = "is_cross_market_allowed", nullable = false)
    var isCrossMarketAllowed: Boolean = isCrossMarketAllowed
        protected set

    @Column(name = "is_detailed_bid", nullable = false)
    var isDetailedBid: Boolean = isDetailedBid
        protected set

    @Column(name = "bid_method", length = 50)
    var bidMethod: String? = bidMethod
        protected set

    @Column(name = "joint_venture_method", length = 50)
    var jointVentureMethod: String? = jointVentureMethod
        protected set

    @Column(name = "notice_url", length = 1000)
    var noticeUrl: String? = noticeUrl
        protected set

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null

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
