package kr.co.mate.mate_api.domain.bid.entity

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import java.math.BigDecimal
import java.time.LocalDateTime

class BidNotice(
    val bidNtceNo: String,
    bidNtceOrd: String,
    noticeName: String,
    noticePublishedAt: LocalDateTime? = null,
    bidQualificationRegistrationDeadlineAt: LocalDateTime? = null,
    bidType: BidType = BidType.CONSTRUCTION,
    status: BidNoticeStatus = BidNoticeStatus.NORMAL,
    noticeChangedAt: LocalDateTime? = null,
    changeReason: String? = null,
    bidBeginDate: LocalDateTime? = null,
    bidEndDate: LocalDateTime? = null,
    openDate: LocalDateTime? = null,
    orderAgencyName: String? = null,
    noticeAgencyOfficerName: String? = null,
    noticeAgencyOfficerPhone: String? = null,
    noticeAgencyOfficerEmail: String? = null,
    demandAgencyName: String? = null,
    demandAgencyOfficerEmail: String? = null,
    orderingRegion: Region? = null,
    orderingRegionName: String? = null,
    amountMetadata: BidNoticeAmountMetadata = BidNoticeAmountMetadata(),
    procedureMetadata: BidNoticeProcedureMetadata = BidNoticeProcedureMetadata(),
    eligibilityMetadata: BidNoticeEligibilityMetadata = BidNoticeEligibilityMetadata(),
    jointSupplyMetadata: BidNoticeJointSupplyMetadata = BidNoticeJointSupplyMetadata(),
    contractMethod: ContractMethod? = null,
    successfulBidMethod: String? = null,
    lowerBoundRate: BigDecimal? = null,
    isLocalRestricted: Boolean = false,
    isIndustryRestricted: Boolean = false,
    isSiteExplanationRequired: Boolean = false,
    isPqRequired: Boolean = false,
    isDetailedBid: Boolean = false,
    bidMethod: String? = null,
    noticeUrl: String? = null,
    contractMethodGrade: Int? = null,
    contractMethodRaw: String? = null,
) {
    var bidNtceOrd: String = bidNtceOrd
        protected set

    var noticeName: String = noticeName
        protected set

    var noticePublishedAt: LocalDateTime? = noticePublishedAt
        protected set

    var bidQualificationRegistrationDeadlineAt: LocalDateTime? = bidQualificationRegistrationDeadlineAt
        protected set

    var bidType: BidType = bidType
        protected set

    var status: BidNoticeStatus = status
        protected set

    /** 나라장터가 제공한 사용자 표시용 공고 변경·취소 시각이다. */
    var noticeChangedAt: LocalDateTime? = noticeChangedAt
        protected set

    /** 나라장터가 제공한 변경·취소 사유 원문이다. */
    var changeReason: String? = changeReason
        protected set

    var bidBeginDate: LocalDateTime? = bidBeginDate
        protected set

    var bidEndDate: LocalDateTime? = bidEndDate
        protected set

    var openDate: LocalDateTime? = openDate
        protected set

    var orderAgencyName: String? = orderAgencyName
        protected set

    var noticeAgencyOfficerName: String? = noticeAgencyOfficerName
        protected set

    var noticeAgencyOfficerPhone: String? = noticeAgencyOfficerPhone
        protected set

    var noticeAgencyOfficerEmail: String? = noticeAgencyOfficerEmail
        protected set

    var demandAgencyName: String? = demandAgencyName
        protected set

    var demandAgencyOfficerEmail: String? = demandAgencyOfficerEmail
        protected set

    var orderingRegion: Region? = orderingRegion
        protected set

    var orderingRegionName: String? = orderingRegionName
        protected set

    var amountMetadata: BidNoticeAmountMetadata = amountMetadata
        protected set

    var procedureMetadata: BidNoticeProcedureMetadata = procedureMetadata
        protected set

    var eligibilityMetadata: BidNoticeEligibilityMetadata = eligibilityMetadata
        protected set

    var jointSupplyMetadata: BidNoticeJointSupplyMetadata = jointSupplyMetadata
        protected set

    var contractMethod: ContractMethod? = contractMethod
        protected set

    /** 제한경쟁의 명시적 1~7등급이며, 등급이 없는 공고와 기존 행은 null이다. */
    var contractMethodGrade: Int? = contractMethodGrade
        protected set

    /** 공백을 제거하기 전 계약방법 원문이며, 기존 행은 null이다. */
    var contractMethodRaw: String? = contractMethodRaw
        protected set

    var successfulBidMethod: String? = successfulBidMethod
        protected set

    var lowerBoundRate: BigDecimal? = lowerBoundRate
        protected set

    var isLocalRestricted: Boolean = isLocalRestricted
        protected set

    var isIndustryRestricted: Boolean = isIndustryRestricted
        protected set

    var isSiteExplanationRequired: Boolean = isSiteExplanationRequired
        protected set

    var isPqRequired: Boolean = isPqRequired
        protected set

    var isDetailedBid: Boolean = isDetailedBid
        protected set

    var bidMethod: String? = bidMethod
        protected set

    var noticeUrl: String? = noticeUrl
        protected set

    /**
     * 최신 공고 값으로 현재 공고를 교체하며 빠진 상세값도 제거한다.
     * @param updated 저장 최신성 판단을 마친 공고 값
     */
    fun update(updated: BidNotice) {
        // Kotlin의 run/apply 활용보다는 명시적 할당이 명확함
        this.bidNtceOrd = updated.bidNtceOrd
        this.noticeName = updated.noticeName
        this.noticePublishedAt = updated.noticePublishedAt
        this.bidQualificationRegistrationDeadlineAt = updated.bidQualificationRegistrationDeadlineAt
        this.bidType = updated.bidType
        this.status = updated.status
        this.noticeChangedAt = updated.noticeChangedAt
        this.changeReason = updated.changeReason
        this.bidBeginDate = updated.bidBeginDate
        this.bidEndDate = updated.bidEndDate
        this.openDate = updated.openDate
        this.orderAgencyName = updated.orderAgencyName
        this.noticeAgencyOfficerName = updated.noticeAgencyOfficerName
        this.noticeAgencyOfficerPhone = updated.noticeAgencyOfficerPhone
        this.noticeAgencyOfficerEmail = updated.noticeAgencyOfficerEmail
        this.demandAgencyName = updated.demandAgencyName
        this.demandAgencyOfficerEmail = updated.demandAgencyOfficerEmail
        this.orderingRegionName = updated.orderingRegionName
        this.amountMetadata = updated.amountMetadata
        this.procedureMetadata = updated.procedureMetadata
        this.eligibilityMetadata = updated.eligibilityMetadata
        this.jointSupplyMetadata = updated.jointSupplyMetadata
        this.contractMethod = updated.contractMethod
        this.contractMethodGrade = updated.contractMethodGrade
        this.contractMethodRaw = updated.contractMethodRaw
        this.successfulBidMethod = updated.successfulBidMethod
        this.lowerBoundRate = updated.lowerBoundRate
        this.isLocalRestricted = updated.isLocalRestricted
        this.isIndustryRestricted = updated.isIndustryRestricted
        this.isSiteExplanationRequired = updated.isSiteExplanationRequired
        this.isPqRequired = updated.isPqRequired
        this.isDetailedBid = updated.isDetailedBid
        this.bidMethod = updated.bidMethod
        this.noticeUrl = updated.noticeUrl
    }
}
