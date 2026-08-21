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

/** 공고 공통 정보와 독립 표시 행, 공고별 관리 metadata를 한 목록 item으로 묶는다. */
data class AdminBidNoticeListItemResult(
    val notice: BidNoticeSummaryResult,
    val row: AdminBidNoticeListRowResult,
    val admin: AdminBidNoticeListMetadataResult,
)

/** 관리자 목록에서 독립적으로 pagination되는 표시 행의 identity 종류다. */
enum class AdminBidNoticeListRowKind {
    NOTICE,
    CLASSIFICATION,
}

/** Application이 identity와 availability 불변식을 검증해 반환하는 표시 행이다. */
data class AdminBidNoticeListRowResult(
    val kind: AdminBidNoticeListRowKind,
    val bidClsfcNo: String?,
    val knownClassificationCount: Int,
    val observedAt: OffsetDateTime?,
    val baseAmount: Long?,
    val baseAmountAvailability: BidNoticeValueAvailability,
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
