package kr.co.mate.mate_api.domain.bid.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus;
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType;
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod;
import kr.co.mate.mate_api.domain.bid.vo.Money;
import kr.co.mate.mate_api.global.common.BaseEntity;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.SQLRestriction;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "bid_notices")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@SQLRestriction("deleted_at IS NULL")
public class BidNotice extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 식별자
    @Column(name = "bid_ntce_no", length = 20, nullable = false)
    private String bidNtceNo;

    @Column(name = "bid_ntce_ord", length = 10, nullable = false)
    private String bidNtceOrd;

    // 기본 정보
    @Column(name = "notice_name", length = 500, nullable = false)
    private String noticeName;

    @Enumerated(EnumType.STRING)
    @Column(name = "bid_type", length = 20, nullable = false)
    private BidType bidType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private BidNoticeStatus status;

    // 일정 정보
    @Column(name = "bid_begin_date")
    private LocalDateTime bidBeginDate;

    @Column(name = "bid_end_date")
    private LocalDateTime bidEndDate;

    @Column(name = "open_date")
    private LocalDateTime openDate;

    // 기관 정보
    @Column(name = "order_agency_name", length = 100)
    private String orderAgencyName;

    @Column(name = "demand_agency_name", length = 100)
    private String demandAgencyName;

    // 발주 지역 정보
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ordering_region_id")
    private Region orderingRegion;

    @Column(name = "ordering_region_name", length = 100)
    private String orderingRegionName; // 역정규화 필드

    // 금액 정보
    @Column(name = "budget_amount")
    private Money budgetAmount;

    @Column(name = "estimated_price")
    private Money estimatedPrice;

    @Column(name = "base_price")
    private Money basePrice;

    // 계약 및 입찰 방식
    @Enumerated(EnumType.STRING)
    @Column(name = "contract_method", length = 30)
    private ContractMethod contractMethod;

    @Column(name = "successful_bid_method", length = 100)
    private String successfulBidMethod;

    @Column(name = "lower_bound_rate", precision = 5, scale = 3)
    private BigDecimal lowerBoundRate;

    // A값 관련
    @Column(name = "has_a_value", nullable = false)
    private boolean hasAValue = false;

    @Column(name = "pure_construction_cost")
    private Money pureConstructionCost;

    // 상세 태그 플래그 (검색 최적화용)
    @Column(name = "is_local_restricted", nullable = false)
    private boolean isLocalRestricted = false;

    @Column(name = "is_industry_restricted", nullable = false)
    private boolean isIndustryRestricted = false;

    @Column(name = "is_site_explanation_required", nullable = false)
    private boolean isSiteExplanationRequired = false;

    @Column(name = "is_joint_venture_mandatory", nullable = false)
    private boolean isJointVentureMandatory = false;

    @Column(name = "is_pq_required", nullable = false)
    private boolean isPqRequired = false;

    @Column(name = "is_performance_record_required", nullable = false)
    private boolean isPerformanceRecordRequired = false;

    @Column(name = "is_cross_market_allowed", nullable = false)
    private boolean isCrossMarketAllowed = false;

    @Column(name = "is_detailed_bid", nullable = false)
    private boolean isDetailedBid = false;

    @Column(name = "bid_method", length = 50)
    private String bidMethod;

    @Column(name = "joint_venture_method", length = 50)
    private String jointVentureMethod;

    // 메타 정보
    @Column(name = "notice_url", length = 1000)
    private String noticeUrl;

    @Builder
    private BidNotice(String bidNtceNo, String bidNtceOrd, String noticeName, BidType bidType, BidNoticeStatus status, 
                      LocalDateTime bidBeginDate, LocalDateTime bidEndDate, LocalDateTime openDate, 
                      String orderAgencyName, String demandAgencyName, String orderingRegionName, 
                      Money budgetAmount, Money estimatedPrice, Money basePrice, 
                      ContractMethod contractMethod, String successfulBidMethod, BigDecimal lowerBoundRate, 
                      boolean hasAValue, Money pureConstructionCost, boolean isLocalRestricted, 
                      boolean isIndustryRestricted, boolean isSiteExplanationRequired, boolean isJointVentureMandatory, 
                      boolean isPqRequired, boolean isPerformanceRecordRequired, boolean isCrossMarketAllowed, 
                      boolean isDetailedBid, String bidMethod, String jointVentureMethod, String noticeUrl) {
        this.bidNtceNo = bidNtceNo;
        this.bidNtceOrd = bidNtceOrd;
        this.noticeName = noticeName;
        this.bidType = bidType != null ? bidType : BidType.CONSTRUCTION;
        this.status = status != null ? status : BidNoticeStatus.NORMAL;
        this.bidBeginDate = bidBeginDate;
        this.bidEndDate = bidEndDate;
        this.openDate = openDate;
        this.orderAgencyName = orderAgencyName;
        this.demandAgencyName = demandAgencyName;
        this.orderingRegionName = orderingRegionName;
        this.budgetAmount = budgetAmount != null ? budgetAmount : Money.ZERO;
        this.estimatedPrice = estimatedPrice;
        this.basePrice = basePrice;
        this.contractMethod = contractMethod;
        this.successfulBidMethod = successfulBidMethod;
        this.lowerBoundRate = lowerBoundRate;
        this.hasAValue = hasAValue;
        this.pureConstructionCost = pureConstructionCost;
        this.isLocalRestricted = isLocalRestricted;
        this.isIndustryRestricted = isIndustryRestricted;
        this.isSiteExplanationRequired = isSiteExplanationRequired;
        this.isJointVentureMandatory = isJointVentureMandatory;
        this.isPqRequired = isPqRequired;
        this.isPerformanceRecordRequired = isPerformanceRecordRequired;
        this.isCrossMarketAllowed = isCrossMarketAllowed;
        this.isDetailedBid = isDetailedBid;
        this.bidMethod = bidMethod;
        this.jointVentureMethod = jointVentureMethod;
        this.noticeUrl = noticeUrl;
    }

    public void update(BidNotice updated) {
        this.bidNtceOrd = updated.getBidNtceOrd();
        this.noticeName = updated.getNoticeName();
        this.bidType = updated.getBidType();
        this.status = updated.getStatus();
        this.bidBeginDate = updated.getBidBeginDate();
        this.bidEndDate = updated.getBidEndDate();
        this.openDate = updated.getOpenDate();
        this.orderAgencyName = updated.getOrderAgencyName();
        this.demandAgencyName = updated.getDemandAgencyName();
        this.orderingRegionName = updated.getOrderingRegionName();
        this.budgetAmount = updated.getBudgetAmount();
        this.estimatedPrice = updated.getEstimatedPrice();
        this.basePrice = updated.getBasePrice();
        this.contractMethod = updated.getContractMethod();
        this.successfulBidMethod = updated.getSuccessfulBidMethod();
        this.lowerBoundRate = updated.getLowerBoundRate();
        this.hasAValue = updated.isHasAValue();
        this.pureConstructionCost = updated.getPureConstructionCost();
        this.isLocalRestricted = updated.isLocalRestricted();
        this.isIndustryRestricted = updated.isIndustryRestricted();
        this.isSiteExplanationRequired = updated.isSiteExplanationRequired();
        this.isJointVentureMandatory = updated.isJointVentureMandatory();
        this.isPqRequired = updated.isPqRequired();
        this.isPerformanceRecordRequired = updated.isPerformanceRecordRequired();
        this.isCrossMarketAllowed = updated.isCrossMarketAllowed();
        this.isDetailedBid = updated.isDetailedBid();
        this.bidMethod = updated.getBidMethod();
        this.jointVentureMethod = updated.getJointVentureMethod();
        this.noticeUrl = updated.getNoticeUrl();
    }
}
