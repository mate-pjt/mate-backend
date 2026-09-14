package kr.co.mate.mate_api.application.port.out.bid.purchaseitem

import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemManualCollectionFailCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemManualCollectionInsertCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualTriggerStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime
import java.util.UUID

interface BidNoticePurchaseItemManualCollectionPort {
    fun lockIdempotencyKey(idempotencyKey: String)

    fun findByIdempotencyKey(idempotencyKey: String): PurchaseItemManualCollectionRecord?

    fun lockNotice(bidNoticeId: Long): PurchaseItemManualNotice?

    fun findActive(bidNoticeId: Long): PurchaseItemManualCollectionRecord?

    fun insert(command: PurchaseItemManualCollectionInsertCommand): PurchaseItemManualCollectionRecord

    /** HTTP 호출과 분리해 제출 가능하거나 SUBMITTING timeout이 지난 ID snapshot만 조회한다. */
    fun findTriggerCandidateIds(
        now: OffsetDateTime,
        submittingBefore: OffsetDateTime,
        limit: Int,
    ): List<Long>

    fun claimTriggerSubmission(
        requestId: Long,
        submissionToken: UUID,
        claimedAt: OffsetDateTime,
        submittingBefore: OffsetDateTime,
    ): PurchaseItemManualTriggerSubmission?

    fun markTriggerSubmitted(
        submission: PurchaseItemManualTriggerSubmission,
        submittedAt: OffsetDateTime,
    ): Boolean

    fun markTriggerTransientFailure(
        submission: PurchaseItemManualTriggerSubmission,
        nextRetryAt: OffsetDateTime,
        updatedAt: OffsetDateTime,
    ): Boolean

    fun markTriggerPermanentFailure(
        submission: PurchaseItemManualTriggerSubmission,
        errorCode: String,
        errorMessage: String,
        failedAt: OffsetDateTime,
    ): Boolean

    fun claim(
        requestId: Long,
        triggerGeneration: Long,
        token: UUID,
        claimedAt: OffsetDateTime,
    ): PurchaseItemManualCollectionRecord?

    fun findByIdForUpdate(requestId: Long): PurchaseItemManualCollectionRecord?

    fun findByRunIdForUpdate(collectionRunId: Long): PurchaseItemManualCollectionRecord?

    fun findStaleProcessing(
        startedBefore: OffsetDateTime,
        limit: Int,
    ): List<PurchaseItemManualStaleRecord>

    fun recoverPending(
        requestId: Long,
        token: UUID,
        updatedAt: OffsetDateTime,
    ): Boolean

    fun complete(command: PurchaseItemManualCollectionCompleteCommand): Boolean

    fun fail(command: PurchaseItemManualCollectionFailCommand): Boolean
}

data class PurchaseItemManualNotice(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val businessType: BidType,
    val sourceVersionAt: OffsetDateTime?,
)

data class PurchaseItemManualCollectionRecord(
    val requestId: Long,
    val manualExecutionId: UUID,
    val idempotencyKey: String,
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val businessType: BidType,
    val status: BidNoticePurchaseItemManualCollectionStatus,
    val collectionRunId: Long,
    val collectionTargetId: Long,
    val directRequestKey: String,
    val processingToken: UUID?,
    val processingStartedAt: OffsetDateTime?,
    val completedAt: OffsetDateTime?,
    val lastErrorCode: String?,
    val lastErrorMessage: String?,
    val createdAt: OffsetDateTime,
    val triggerGeneration: Long = 1,
    val triggerAttemptCount: Int = 0,
    val triggerStatus: BidNoticePurchaseItemManualTriggerStatus = BidNoticePurchaseItemManualTriggerStatus.PENDING,
    val triggerSubmissionToken: UUID? = null,
    val triggerSubmissionStartedAt: OffsetDateTime? = null,
    val nextRetryAt: OffsetDateTime? = null,
    val requestedByPrincipal: String,
    val requestedByOperatorId: Long?,
)

data class PurchaseItemManualStaleRecord(
    val requestId: Long,
    val processingToken: UUID,
)

data class PurchaseItemManualTriggerSubmission(
    val requestId: Long,
    val triggerGeneration: Long,
    val triggerAttemptCount: Int,
    val submissionToken: UUID,
)

fun interface BidNoticePurchaseItemManualCollectionTriggerPort {
    /**
     * commit된 구매품목 요청의 제출 회차를 외부 실행기에 전달한다. 비활성 환경이면 외부 요청 없이 RT001로 거절한다.
     * @param requestId commit된 수동 요청 식별자
     * @param triggerGeneration 지난 재시도와 구분하는 현재 제출 회차
     * @throws kr.co.mate.mate_api.global.exception.MateException 런타임에서 외부 실행을 금지한 경우
     */
    fun trigger(
        requestId: Long,
        triggerGeneration: Long,
    )
}

open class ManualCollectionTriggerTransientException(
    message: String,
    cause: Throwable,
) : RuntimeException(message, cause)

open class ManualCollectionTriggerPermanentException(
    val statusCode: Int,
    message: String,
    cause: Throwable,
) : RuntimeException(message, cause)
