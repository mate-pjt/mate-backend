package kr.co.mate.mate_api.application.port.input.bid.adminnotice.list

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeAction
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeDataQualityStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityIssueCode
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeSummaryResult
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

data class AdminBidNoticeListMetadataResult(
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

enum class AdminBidNoticeExclusionStatus {
    INCLUDED,
}
