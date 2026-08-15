package kr.co.mate.mate_api.application.port.input.bid.adminnotice.list

import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import java.math.BigDecimal
import java.time.LocalDate

/** 공개 목록 조건과 운영용 확장 조건을 함께 전달하는 관리자 목록 입력이다. */
data class AdminBidNoticeListQuery(
    val publicQuery: BidNoticeListQuery,
    val scheduleStatus: AdminBidNoticeScheduleStatus? = null,
    val dateType: AdminBidNoticeDateType = AdminBidNoticeDateType.BID_CLOSE,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val industryKeyword: String? = null,
    val participationRegionKeyword: String? = null,
    val eligibilityFlags: Set<AdminBidNoticeEligibilityFlag> = emptySet(),
    val amountType: AdminBidNoticeAmountType = AdminBidNoticeAmountType.BASE_PRICE,
    val amountMin: Long? = null,
    val amountMax: Long? = null,
    val amountPresence: AdminBidNoticeAmountPresence? = null,
    val lowerBoundRateMin: BigDecimal? = null,
    val lowerBoundRateMax: BigDecimal? = null,
    val baseAmountStatuses: Set<BidNoticeBaseAmountPublicationStatus> = emptySet(),
    val aValueStatuses: Set<BidNoticeAValueAcquisitionStatus> = emptySet(),
    val participationRegionStatuses: Set<BidNoticeEnrichmentStatus> = emptySet(),
    val regionMappingStatuses: Set<BidNoticeParticipationRegionMappingStatus> = emptySet(),
    val dataQualityFlags: Set<AdminBidNoticeDataQualityFlag> = emptySet(),
    val quickFilters: Set<AdminBidNoticeQuickFilter> = emptySet(),
    val sort: AdminBidNoticeListSort = AdminBidNoticeListSort.BID_CLOSE_ASC,
)

enum class AdminBidNoticeScheduleStatus {
    UPCOMING,
    OPEN,
    CLOSED,
    OPENED,
}

enum class AdminBidNoticeDateType {
    NOTICE_PUBLISHED,
    BID_BEGIN,
    BID_CLOSE,
    OPEN,
}

enum class AdminBidNoticeEligibilityFlag {
    LOCAL_RESTRICTED,
    JOINT_VENTURE_MANDATORY,
    PQ_REQUIRED,
    PERFORMANCE_RECORD_REQUIRED,
    SITE_EXPLANATION_REQUIRED,
    CROSS_MARKET_ALLOWED,
    DETAILED_BID,
}

enum class AdminBidNoticeAmountType {
    BUDGET,
    ESTIMATED_PRICE,
    BASE_PRICE,
}

enum class AdminBidNoticeAmountPresence {
    HAS_VALUE,
    MISSING,
}

enum class AdminBidNoticeDataQualityFlag {
    MISSING_SCHEDULE,
    MISSING_AMOUNT,
    PUBLISHED_BASE_PRICE_MISSING,
    LOCAL_RESTRICTED_WITHOUT_REGION,
    INDUSTRY_RESTRICTED_WITHOUT_INDUSTRY,
    ORIGINAL_NOTICE_MISSING,
}

enum class AdminBidNoticeQuickFilter {
    ACTION_REQUIRED,
    ENRICHMENT_INCOMPLETE,
    COLLECTION_FAILED,
    A_VALUE_REVIEW,
    BASE_AMOUNT_MISSING,
    REGION_REVIEW,
    INDUSTRY_MISSING,
    DATA_ANOMALY,
    CLOSING_TODAY,
    CHANGED_OR_CANCELLED,
}

enum class AdminBidNoticeListSort {
    BID_CLOSE_ASC,
    BID_CLOSE_DESC,
    UPDATED_DESC,
    AMOUNT_DESC,
}
