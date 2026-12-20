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
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 분류별로 나눈 공고 행과 페이지 번호·전체 건수를 전달하는 관리자 목록 응답이다. */
data class AdminBidNoticeListResponse(
    val items: List<AdminBidNoticeListItemResponse>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
    val hasNext: Boolean,
)

/** 공고 기본 정보, 목록의 한 행, 관리자용 수집·공개 상태를 함께 전달한다. */
data class AdminBidNoticeListItemResponse(
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val notice: BidNoticeSummaryResponse,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val row: AdminBidNoticeListRowResponse,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val management: AdminBidNoticeManagementSummaryResponse,
)

/** 공고 전체 행인지 특정 분류 행인지와 금액 제공 여부를 전달하며, 값이 없어도 JSON 항목을 생략하지 않는다. */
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
    @field:Schema(nullable = true, requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0")
    val baseAmount: BigDecimal?,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val baseAmountAvailability: BidNoticeValueAvailability,
)

/** 관리자 공고 목록에서 한 공고의 사용자 공개 여부와 현재 수집·품질 상태를 전달한다. */
data class AdminBidNoticeManagementSummaryResponse(
    val scope: BidNoticeBaseAmountScope,
    val knownClassificationCount: Int,
    val providedValueCount: Int,
    val minBaseAmount: BigDecimal?,
    val maxBaseAmount: BigDecimal?,
    val singleBaseAmount: BigDecimal?,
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
    @field:Schema(description = "일반 사용자가 이 공고를 조회할 수 있으면 true")
    val userPublished: Boolean,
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

/** 관리자 공고 상세에서 사용자 공개 여부와 현재 수집·품질·운영 상태를 전달한다. */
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
    @field:Schema(description = "일반 사용자가 이 공고를 조회할 수 있으면 true")
    val userPublished: Boolean,
)
