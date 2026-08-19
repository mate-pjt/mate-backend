package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeExclusionStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeAction
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeDataQualityStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityIssueCode
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import java.time.OffsetDateTime

data class AdminBidNoticeListResponse(
    val items: List<AdminBidNoticeListItemResponse>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
    val hasNext: Boolean,
)

data class AdminBidNoticeListItemResponse(
    val notice: BidNoticeSummaryResponse,
    val management: AdminBidNoticeManagementSummaryResponse,
)

data class AdminBidNoticeManagementSummaryResponse(
    val scope: BidNoticeBaseAmountScope,
    val knownClassificationCount: Int,
    val providedValueCount: Int,
    val minBaseAmount: Long?,
    val maxBaseAmount: Long?,
    val singleBaseAmount: Long?,
    val lastCompleteSnapshotAt: OffsetDateTime?,
    val classificationCatalogAvailability: BidNoticeValueAvailability,
    val licenseLimitStatus: BidNoticeEnrichmentStatus,
    val displayState: AdminBidNoticeCompactDisplayStateResponse,
    val dataQualityStatus: AdminBidNoticeDataQualityStatus,
    val qualityIssueCount: Int,
    val qualityIssueCodes: List<AdminBidNoticeQualityIssueCode>,
    val latestCollectionRunId: Long?,
    val lastCollectedAt: OffsetDateTime?,
    val lastEnrichedAt: OffsetDateTime?,
    val updatedAt: OffsetDateTime,
    val revision: String,
    val exclusionStatus: AdminBidNoticeExclusionStatus,
    val availableActions: List<AdminBidNoticeAction>,
)

data class AdminBidNoticeCompactDisplayStateResponse(
    val licenseLimit: BidNoticeSectionCollectionState,
    val participationRegion: BidNoticeSectionCollectionState,
    val baseAmount: BidNoticeSectionCollectionState,
    val aValue: BidNoticeSectionCollectionState,
    val purchaseItem: BidNoticeSectionCollectionState,
    val purchaseItemStatus: BidNoticeEnrichmentStatus,
    val bidResult: BidNoticeSectionCollectionState,
    val bidResultCompleteness: BidNoticeResultSectionCompleteness,
    val projectAmountAvailability: BidNoticeValueAvailability,
    val pureConstructionCostAvailability: BidNoticeValueAvailability,
)

data class AdminBidNoticeManagementResponse(
    val bidNoticeId: Long,
    val licenseLimitStatus: BidNoticeEnrichmentStatus,
    val dataQualityStatus: AdminBidNoticeDataQualityStatus,
    val qualityIssueCount: Int,
    val qualityIssueCodes: List<AdminBidNoticeQualityIssueCode>,
    val latestCollectionRunId: Long?,
    val lastCollectedAt: OffsetDateTime?,
    val lastEnrichedAt: OffsetDateTime?,
    val updatedAt: OffsetDateTime,
    val revision: String,
    val exclusionStatus: AdminBidNoticeExclusionStatus,
    val availableActions: List<AdminBidNoticeAction>,
)
