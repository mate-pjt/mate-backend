package kr.co.mate.mate_api.application.port.input.bid.purchaseitem

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import java.util.UUID

/** 외부 구매품목 수집이 허용된 환경에서 운영자의 수동 요청을 접수한다. */
fun interface BidNoticePurchaseItemManualCollectionCreateUseCase {
    /**
     * 수동 수집을 접수하거나 같은 멱등 요청의 기존 결과를 반환한다.
     * @param command 물품 공고와 운영자·멱등 요청 식별자
     * @return 새 요청 또는 같은 요청의 기존 실행 정보
     * @throws kr.co.mate.mate_api.global.exception.MateException 비활성 환경이면 RT001로 거절하며 DB·감사·이벤트를 변경하지 않는다
     */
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
    /** 이미 지난 제출 회차이거나 아직 Airflow에 제출되지 않은 요청이면 오류 대신 처리 대상이 아님을 반환한다. */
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
    /**
     * 수동 수집을 끝내고 공고별 수집 대상, 결과 확인, 원문 처리 기록이 모두 맞으면 공개 여부 판단에 반영한다.
     * 같은 완료 요청이 다시 오면 저장된 요청은 바꾸지 않고 최초 완료 시각에 남은 기록을 다시 확인한다.
     *
     * @param command 종료할 수동 요청의 식별자와 현재 처리권
     * @return 수동 요청과 수집 작업의 최종 상태 및 이미 처리한 완료 요청이었는지 여부
     */
    fun complete(command: BidNoticePurchaseItemManualCollectionCompleteCommand): BidNoticePurchaseItemManualCollectionTerminalResult
}

data class BidNoticePurchaseItemManualCollectionCompleteCommand(
    val requestId: Long,
    val manualProcessingToken: UUID,
    val terminalErrorCode: String? = null,
    val terminalErrorMessage: String? = null,
)

fun interface BidNoticePurchaseItemManualCollectionFailureUseCase {
    /**
     * 수동 수집을 실패로 끝내고 실제 공고별 실패 기록이 있는 경우에만 공개 여부 판단에 반영한다.
     * 같은 실패 요청이 다시 오면 처음 저장한 실패 정보와 완료 시각으로 기록을 다시 확인하되 수동 요청은 바꾸지 않는다.
     *
     * @param command 실패할 수동 요청의 현재 처리권, 안전한 오류 정보와 감사 원인
     * @return 수동 요청과 수집 작업의 실패 상태 및 이미 처리한 실패 요청이었는지 여부
     */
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
