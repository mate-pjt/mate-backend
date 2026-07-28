package kr.co.mate.mate_api.application.port.input.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentInclusionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentReviewStatus
import java.time.OffsetDateTime

interface BidNoticeAValueComponentReviewUseCase {
    fun getReviewTargets(limit: Int): List<BidNoticeAValueComponentReviewResult>

    fun approve(command: BidNoticeAValueComponentApproveCommand): BidNoticeAValueComponentReviewResult

    fun reject(command: BidNoticeAValueComponentRejectCommand): BidNoticeAValueComponentReviewResult
}

data class BidNoticeAValueComponentApproveCommand(
    val definitionId: Long,
    val componentCode: String,
    val componentName: String,
    val inclusionMode: BidNoticeAValueComponentInclusionMode,
    val sourceFlagField: String?,
    val effectiveFrom: OffsetDateTime,
    val effectiveTo: OffsetDateTime?,
    val officialSource: String,
    val officialVersion: String?,
    val approvedBy: String,
)

data class BidNoticeAValueComponentRejectCommand(
    val definitionId: Long,
)

data class BidNoticeAValueComponentReviewResult(
    val definitionId: Long,
    val componentCode: String?,
    val sourceAmountField: String,
    val componentName: String?,
    val reviewStatus: BidNoticeAValueComponentReviewStatus,
    val inclusionMode: BidNoticeAValueComponentInclusionMode?,
    val sourceFlagField: String?,
    val effectiveFrom: OffsetDateTime?,
    val effectiveTo: OffsetDateTime?,
    val firstSeenAt: OffsetDateTime?,
    val reprocessRequestId: Long?,
    val duplicate: Boolean,
)
