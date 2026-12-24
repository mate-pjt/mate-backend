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
import java.math.BigDecimal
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

/** 공고 기본 정보, 목록에서 구분할 행, 관리자에게 보여줄 수집·공개 상태를 한 항목으로 묶는다. */
data class AdminBidNoticeListItemResult(
    val notice: BidNoticeSummaryResult,
    val row: AdminBidNoticeListRowResult,
    val admin: AdminBidNoticeListMetadataResult,
)

/** 관리자 목록의 한 행이 공고 전체인지 특정 분류인지 구분한다. */
enum class AdminBidNoticeListRowKind {
    NOTICE,
    CLASSIFICATION,
}

/** 공고 전체 또는 한 분류를 관리자 목록에 표시할 때 필요한 분류번호와 금액 제공 상태다. */
data class AdminBidNoticeListRowResult(
    val kind: AdminBidNoticeListRowKind,
    val bidClsfcNo: String?,
    val knownClassificationCount: Int,
    val observedAt: OffsetDateTime?,
    val baseAmount: BigDecimal?,
    val baseAmountAvailability: BidNoticeValueAvailability,
)

data class AdminBidNoticeBaseAmountSummaryResult(
    val scope: BidNoticeBaseAmountScope,
    val knownClassificationCount: Int,
    val providedValueCount: Int,
    val minBaseAmount: BigDecimal?,
    val maxBaseAmount: BigDecimal?,
    val singleBaseAmount: BigDecimal?,
    val lastCompleteSnapshotAt: OffsetDateTime?,
    val classificationCatalogAvailability: BidNoticeValueAvailability,
)

/** 관리자 목록의 한 공고에 표시할 사용자 공개 여부, 수집 상태, 품질 문제와 가능한 운영 작업을 담는다. */
data class AdminBidNoticeListMetadataResult(
    val scope: BidNoticeBaseAmountScope,
    val knownClassificationCount: Int,
    val providedValueCount: Int,
    val minBaseAmount: BigDecimal?,
    val maxBaseAmount: BigDecimal?,
    val singleBaseAmount: BigDecimal?,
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
    val userPublished: Boolean = false,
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
