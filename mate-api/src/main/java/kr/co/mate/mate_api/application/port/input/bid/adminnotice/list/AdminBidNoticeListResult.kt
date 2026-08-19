package kr.co.mate.mate_api.application.port.input.bid.adminnotice.list

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeAction
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeDataQualityStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityIssueCode
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeSummaryResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import java.time.OffsetDateTime

data class AdminBidNoticeListResult(
    val items: List<AdminBidNoticeListItemResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
) {
    val totalPages: Int
        get() = if (size <= 0 || totalElements == 0L) 0 else ((totalElements + size - 1) / size).toInt()
    val hasNext: Boolean
        get() = page + 1 < totalPages
}

data class AdminBidNoticeListItemResult(
    val notice: BidNoticeSummaryResult,
    val admin: AdminBidNoticeListMetadataResult,
)

data class AdminBidNoticeBaseAmountSummaryResult(
    val scope: BidNoticeBaseAmountScope,
    val knownClassificationCount: Int,
    val providedValueCount: Int,
    val minBaseAmount: Long?,
    val maxBaseAmount: Long?,
    val singleBaseAmount: Long?,
    val lastCompleteSnapshotAt: OffsetDateTime?,
    val classificationCatalogAvailability: BidNoticeValueAvailability,
)

data class AdminBidNoticeListMetadataResult(
    val scope: BidNoticeBaseAmountScope,
    val knownClassificationCount: Int,
    val providedValueCount: Int,
    val minBaseAmount: Long?,
    val maxBaseAmount: Long?,
    val singleBaseAmount: Long?,
    val lastCompleteSnapshotAt: OffsetDateTime?,
    val classificationCatalogAvailability: BidNoticeValueAvailability,
    val licenseLimitStatus: BidNoticeEnrichmentStatus,
    val displayState: AdminBidNoticeCompactDisplayStateResult,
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

data class AdminBidNoticeCompactDisplayStateResult(
    val licenseLimit: BidNoticeSectionCollectionState,
    val participationRegion: BidNoticeSectionCollectionState,
    val baseAmount: BidNoticeSectionCollectionState,
    val aValue: BidNoticeSectionCollectionState,
    val purchaseItem: BidNoticeSectionCollectionState,
    val purchaseItemStatus: BidNoticeEnrichmentStatus,
    val bidResult: BidNoticeSectionCollectionState,
    val projectAmountAvailability: BidNoticeValueAvailability,
    val pureConstructionCostAvailability: BidNoticeValueAvailability,
    val bidResultCompleteness: BidNoticeResultSectionCompleteness,
)

enum class AdminBidNoticeExclusionStatus {
    INCLUDED,
}
