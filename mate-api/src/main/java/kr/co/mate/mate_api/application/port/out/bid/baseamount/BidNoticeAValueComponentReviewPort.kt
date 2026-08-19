package kr.co.mate.mate_api.application.port.out.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentApproveCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReprocessResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReviewResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueComponentReprocessFinalizeCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

interface BidNoticeAValueComponentReviewPort {
    fun findReviewTargets(limit: Int): List<BidNoticeAValueComponentReviewResult>

    fun approve(
        command: BidNoticeAValueComponentApproveCommand,
        approvedAt: OffsetDateTime,
    ): BidNoticeAValueComponentReviewResult

    fun reject(
        definitionId: Long,
        rejectedAt: OffsetDateTime,
    ): BidNoticeAValueComponentReviewResult

    fun claimNextBatch(currentAt: OffsetDateTime): BidNoticeAValueComponentReprocessClaim?

    fun findPayloadBatch(
        claim: BidNoticeAValueComponentReprocessClaim,
        limit: Int,
    ): List<BidNoticeAValueComponentReprocessPayload>

    fun finalizeBatch(command: BidNoticeAValueComponentReprocessFinalizeCommand): Boolean

    fun recordTransientFailure(
        requestId: Long,
        previousFailureCount: Int,
        failedAt: OffsetDateTime,
        errorCode: String,
        errorMessage: String,
    )

    fun recordPermanentFailure(
        requestId: Long,
        failedAt: OffsetDateTime,
        errorCode: String,
        errorMessage: String,
    )

    fun retry(
        requestId: Long,
        retriedAt: OffsetDateTime,
    ): BidNoticeAValueComponentReprocessResult
}

data class BidNoticeAValueComponentReprocessClaim(
    val requestId: Long,
    val definitionId: Long,
    val sourceAmountField: String,
    val inclusionMode: String,
    val sourceFlagField: String?,
    val effectiveFrom: OffsetDateTime?,
    val effectiveTo: OffsetDateTime?,
    val reprocessFromAt: OffsetDateTime,
    val lastSourcePayloadId: Long?,
    val consecutiveFailureCount: Int,
)

data class BidNoticeAValueComponentReprocessPayload(
    val sourcePayloadId: Long,
    val sourceOperation: BidNoticeBaseAmountSourceOperation,
    val businessType: BidType,
    val fetchedAt: OffsetDateTime,
    val payloadJson: JsonNode,
)

data class BidNoticeAValueComponentReprocessItem(
    val sourcePayloadId: Long,
    val sourceOperation: BidNoticeBaseAmountSourceOperation,
    val sourceAt: OffsetDateTime,
    val itemIndex: Int,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val amount: Long?,
    val included: Boolean?,
    val sourceFlagValue: String?,
    val errorCode: String?,
    val errorField: String?,
    val errorMessage: String?,
)
