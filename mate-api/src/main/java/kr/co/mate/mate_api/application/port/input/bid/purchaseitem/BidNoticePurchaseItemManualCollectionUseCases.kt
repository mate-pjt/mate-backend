package kr.co.mate.mate_api.application.port.input.bid.purchaseitem

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import java.util.UUID

fun interface BidNoticePurchaseItemManualCollectionCreateUseCase {
    fun create(command: BidNoticePurchaseItemManualCollectionCreateCommand): BidNoticePurchaseItemManualCollectionCreateResult
}

data class BidNoticePurchaseItemManualCollectionCreateCommand(
    val idempotencyKey: String,
    val bidNoticeId: Long,
    val requestedByPrincipal: String,
    val requestedByOperatorId: Long?,
)

data class BidNoticePurchaseItemManualCollectionCreateResult(
    val requestId: Long,
    val manualExecutionId: UUID,
    val status: BidNoticePurchaseItemManualCollectionStatus,
    val collectionRunId: Long,
    val collectionTargetId: Long,
    val duplicate: Boolean,
)

fun interface BidNoticePurchaseItemManualCollectionClaimUseCase {
    /** 과거 generation 또는 미제출 DAG는 예외 대신 claimed=false로 안전하게 종료한다. */
    fun claim(
        requestId: Long,
        triggerGeneration: Long,
    ): BidNoticePurchaseItemManualCollectionClaimResult
}

data class BidNoticePurchaseItemManualCollectionClaimResult(
    val requestId: Long,
    val claimed: Boolean,
    val collectionRunId: Long?,
    val collectionMode: NaraCollectionMode?,
    val collectionOperation: NaraCollectionRunOperation?,
    val collectionTargetId: Long?,
    val bidNoticeId: Long?,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val businessType: BidType?,
    val sourceOperation: BidNoticePurchaseItemSourceOperation?,
    val directRequestKey: String?,
    val processingToken: UUID?,
    val triggerGeneration: Long,
)

fun interface BidNoticePurchaseItemManualCollectionCompleteUseCase {
    fun complete(command: BidNoticePurchaseItemManualCollectionCompleteCommand): BidNoticePurchaseItemManualCollectionTerminalResult
}

data class BidNoticePurchaseItemManualCollectionCompleteCommand(
    val requestId: Long,
    val manualProcessingToken: UUID,
    val terminalErrorCode: String? = null,
    val terminalErrorMessage: String? = null,
)

fun interface BidNoticePurchaseItemManualCollectionFailureUseCase {
    fun fail(command: BidNoticePurchaseItemManualCollectionFailureCommand): BidNoticePurchaseItemManualCollectionTerminalResult
}

data class BidNoticePurchaseItemManualCollectionFailureCommand(
    val requestId: Long,
    val manualProcessingToken: UUID,
    val errorCode: String,
    val errorMessage: String,
    val auditOrigin: BidNoticePurchaseItemManualCollectionFailureOrigin =
        BidNoticePurchaseItemManualCollectionFailureOrigin.CALLBACK,
)

enum class BidNoticePurchaseItemManualCollectionFailureOrigin {
    CALLBACK,
    SOURCE_JOB_RECOVERY,
}

data class BidNoticePurchaseItemManualCollectionTerminalResult(
    val requestId: Long,
    val status: BidNoticePurchaseItemManualCollectionStatus,
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val operationStatus: NaraCollectionRunOperationStatus,
    val duplicate: Boolean,
)
