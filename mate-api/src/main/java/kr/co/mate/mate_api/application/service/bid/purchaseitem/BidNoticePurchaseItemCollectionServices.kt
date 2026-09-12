package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemCollectionFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemCollectionFailureResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemCollectionFailureUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemTargetSnapshotResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemTargetSnapshotUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemUnresolvedTargetUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemUnresolvedTargetsResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemExternalFailureCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadJobReadinessPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobReadinessQuery
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemTargetOutcome
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.exception.BidNoticePurchaseItemErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** PURCHASE_ITEM target snapshot을 operation 시작과 같은 transaction에서 확정한다. */
@Service
class BidNoticePurchaseItemTargetSnapshotService(
    private val collectionPort: BidNoticePurchaseItemCollectionPort,
    private val clock: Clock,
    private val fence: NaraRangeWriteFenceService,
) : BidNoticePurchaseItemTargetSnapshotUseCase {
    @Transactional
    override fun create(
        collectionRunId: Long,
        rangeOwnership: NaraRangeWriteOwnership?,
    ): BidNoticePurchaseItemTargetSnapshotResult {
        if (collectionRunId <= 0) invalidInput("collectionRunId는 양수여야 합니다.")
        val context = fence.beginForRun(collectionRunId, rangeOwnership, NaraCollectionRunOperation.PURCHASE_ITEM)
        val saved = collectionPort.createSnapshot(collectionRunId, OffsetDateTime.now(clock))
        fence.verifyBeforeFinish(context)
        return BidNoticePurchaseItemTargetSnapshotResult(
            saved.collectionRunId,
            saved.totalCount,
            saved.goodsCount,
            saved.serviceCount,
            saved.duplicate,
        )
    }
}

/** target을 잠근 뒤 나라장터 최종 호출 실패를 상호 배타적 outcome으로 확정한다. */
@Service
class BidNoticePurchaseItemCollectionFailureService(
    private val operationPort: NaraCollectionRunOperationAcceptancePort,
    private val collectionPort: BidNoticePurchaseItemCollectionPort,
    private val manualPort: BidNoticePurchaseItemManualCollectionPort,
    private val fence: NaraRangeWriteFenceService,
) : BidNoticePurchaseItemCollectionFailureUseCase {
    @Transactional
    override fun report(command: BidNoticePurchaseItemCollectionFailureCommand): BidNoticePurchaseItemCollectionFailureResult {
        val context = fence.beginForRun(command.collectionRunId, command.rangeOwnership, NaraCollectionRunOperation.PURCHASE_ITEM)
        val result = reportCurrent(command)
        fence.verifyBeforeFinish(context)
        return result
    }

    private fun reportCurrent(command: BidNoticePurchaseItemCollectionFailureCommand): BidNoticePurchaseItemCollectionFailureResult {
        if (command.collectionRunId <= 0 ||
            command.collectionTargetId <= 0 ||
            command.directRequestKey.isBlank() ||
            command.errorCode.isBlank() ||
            command.errorMessage.isBlank()
        ) {
            invalidInput("구매품목 외부 실패 보고 값이 올바르지 않습니다.")
        }
        if ((command.manualCollectionRequestId == null) != (command.manualProcessingToken == null)) {
            invalidInput("manualCollectionRequestId와 manualProcessingToken은 함께 전달해야 합니다.")
        }
        val manual = validateManualProcessingRight(command)
        val status = operationPort.lockForPayloadIngestion(command.collectionRunId, NaraCollectionRunOperation.PURCHASE_ITEM)
        if (status != NaraCollectionRunOperationStatus.RUNNING && manual?.status != BidNoticePurchaseItemManualCollectionStatus.FAILED) {
            invalidInput("RUNNING PURCHASE_ITEM operation에만 실패를 보고할 수 있습니다.")
        }
        val saved =
            collectionPort.reportExternalFailure(
                PurchaseItemExternalFailureCommand(
                    command.collectionRunId,
                    command.collectionTargetId,
                    command.directRequestKey,
                    command.errorCode.trim(),
                    command.errorMessage.trim(),
                    command.failedAt,
                ),
            )
        return BidNoticePurchaseItemCollectionFailureResult(
            command.collectionRunId,
            saved.targetId,
            BidNoticePurchaseItemTargetOutcome.EXTERNAL_FAILED.name,
            saved.duplicate,
        )
    }

    private fun validateManualProcessingRight(command: BidNoticePurchaseItemCollectionFailureCommand) =
        command.manualCollectionRequestId?.let { requestId ->
            val token = command.manualProcessingToken ?: invalidInput("manualProcessingToken이 필요합니다.")
            val manual = manualPort.findByIdForUpdate(requestId) ?: invalidInput("구매품목 수동 요청을 찾을 수 없습니다.")
            if (manual.processingToken != token ||
                manual.status !in
                setOf(
                    BidNoticePurchaseItemManualCollectionStatus.PROCESSING,
                    BidNoticePurchaseItemManualCollectionStatus.FAILED,
                )
            ) {
                conflict("현재 구매품목 수동 요청 처리권과 일치하지 않는 token입니다.")
            }
            if (manual.collectionRunId != command.collectionRunId ||
                manual.collectionTargetId != command.collectionTargetId ||
                manual.directRequestKey != command.directRequestKey
            ) {
                conflict("수동 요청과 외부 실패의 Run, target 또는 directRequestKey가 일치하지 않습니다.")
            }
            manual
        }
}

/** Window 원문 Job이 모두 terminal인지 확인한 뒤 미해결 target을 고정 상한으로 반환한다. */
@Service
class BidNoticePurchaseItemUnresolvedTargetService(
    private val readinessPort: NaraSourcePayloadJobReadinessPort,
    private val collectionPort: BidNoticePurchaseItemCollectionPort,
) : BidNoticePurchaseItemUnresolvedTargetUseCase {
    override fun find(
        collectionRunId: Long,
        limit: Int,
    ): BidNoticePurchaseItemUnresolvedTargetsResult {
        if (collectionRunId <= 0) invalidInput("collectionRunId는 양수여야 합니다.")
        if (limit !in 1..MAX_UNRESOLVED_LIMIT) invalidInput("limit은 1 이상 $MAX_UNRESOLVED_LIMIT 이하여야 합니다.")
        val readiness =
            readinessPort.findReadiness(
                NaraSourcePayloadJobReadinessQuery(
                    collectionRunId,
                    NaraCollectionRunOperation.PURCHASE_ITEM,
                    NaraBidNoticeQueryType.REGISTERED_AT,
                ),
            )
        if (readiness.pendingCount > 0) conflict("Window 구매품목 원문 처리가 아직 끝나지 않았습니다. pending=${readiness.pendingCount}")
        if (readiness.failedCount > 0) conflict("Window 구매품목 원문 처리에 최종 실패가 있습니다. failed=${readiness.failedCount}")
        val targets = collectionPort.findUnresolved(collectionRunId, limit + 1)
        if (targets.size > limit) {
            throw MateException(
                BidNoticePurchaseItemErrorCode.UNRESOLVED_TARGET_LIMIT_EXCEEDED,
                "미해결 target이 요청 상한 $limit 건을 초과했습니다. collectionRunId=$collectionRunId",
            )
        }
        return BidNoticePurchaseItemUnresolvedTargetsResult(collectionRunId, limit, targets)
    }

    private companion object {
        const val MAX_UNRESOLVED_LIMIT = 1000
    }
}

private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

private fun conflict(message: String): Nothing = throw MateException(GlobalErrorCode.RESOURCE_CONFLICT, message)
