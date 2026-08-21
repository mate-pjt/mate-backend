package kr.co.mate.mate_api.adapter.input.web.bid.response

import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeExclusionStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListRowKind
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeAction
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeDataQualityStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityIssueCode
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import java.time.OffsetDateTime

/** 펼쳐진 표시 행 기준 items와 pagination metadata를 전달하는 관리자 목록 응답이다. */
data class AdminBidNoticeListResponse(
    val items: List<AdminBidNoticeListItemResponse>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
    val hasNext: Boolean,
)

/** 공고 공통 응답, 표시 행, 공고별 management를 필수 필드로 제공하는 목록 item이다. */
data class AdminBidNoticeListItemResponse(
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val notice: BidNoticeSummaryResponse,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val row: AdminBidNoticeListRowResponse,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val management: AdminBidNoticeManagementSummaryResponse,
)

/** Nullable identity와 값도 JSON key를 유지하는 관리자 표시 행 응답이다. */
@JsonInclude(JsonInclude.Include.ALWAYS)
data class AdminBidNoticeListRowResponse(
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val kind: AdminBidNoticeListRowKind,
    @field:Schema(nullable = true, requiredMode = Schema.RequiredMode.REQUIRED, type = "string")
    val bidClsfcNo: String?,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0")
    val knownClassificationCount: Int,
    @field:Schema(nullable = true, requiredMode = Schema.RequiredMode.REQUIRED, type = "string", format = "date-time")
    val observedAt: OffsetDateTime?,
    @field:Schema(nullable = true, requiredMode = Schema.RequiredMode.REQUIRED, format = "int64", minimum = "0")
    val baseAmount: Long?,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val baseAmountAvailability: BidNoticeValueAvailability,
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
