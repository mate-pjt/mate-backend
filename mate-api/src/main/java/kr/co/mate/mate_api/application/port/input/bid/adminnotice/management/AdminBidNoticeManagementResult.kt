package kr.co.mate.mate_api.application.port.input.bid.adminnotice.management

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeExclusionStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeDataQualityStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityIssueCode
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import java.time.OffsetDateTime

/** 관리자 상세에서 공고의 사용자 공개 여부와 현재 수집·품질·운영 상태를 보여줄 결과다. */
data class AdminBidNoticeManagementResult(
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
    val userPublished: Boolean = false,
)

enum class AdminBidNoticeAction {
    RECOLLECT_PURCHASE_ITEMS,
    RECOLLECT_BASE_AMOUNT,
    RECOLLECT_A_VALUE,
}
