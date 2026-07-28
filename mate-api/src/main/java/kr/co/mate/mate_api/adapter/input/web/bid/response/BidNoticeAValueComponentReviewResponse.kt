package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReprocessResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReviewResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentInclusionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentReprocessStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentReviewStatus
import java.time.OffsetDateTime

data class BidNoticeAValueComponentReviewResponse(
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

data class BidNoticeAValueComponentReprocessResponse(
    val requestId: Long,
    val status: BidNoticeAValueComponentReprocessStatus,
    val lastSourcePayloadId: Long?,
    val processedPayloadCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val duplicate: Boolean,
)

fun BidNoticeAValueComponentReviewResult.toResponse(): BidNoticeAValueComponentReviewResponse =
    BidNoticeAValueComponentReviewResponse(
        definitionId = definitionId,
        componentCode = componentCode,
        sourceAmountField = sourceAmountField,
        componentName = componentName,
        reviewStatus = reviewStatus,
        inclusionMode = inclusionMode,
        sourceFlagField = sourceFlagField,
        effectiveFrom = effectiveFrom,
        effectiveTo = effectiveTo,
        firstSeenAt = firstSeenAt,
        reprocessRequestId = reprocessRequestId,
        duplicate = duplicate,
    )

fun BidNoticeAValueComponentReprocessResult.toResponse(): BidNoticeAValueComponentReprocessResponse =
    BidNoticeAValueComponentReprocessResponse(
        requestId = requestId,
        status = status,
        lastSourcePayloadId = lastSourcePayloadId,
        processedPayloadCount = processedPayloadCount,
        succeededItemCount = succeededItemCount,
        failedItemCount = failedItemCount,
        duplicate = duplicate,
    )
