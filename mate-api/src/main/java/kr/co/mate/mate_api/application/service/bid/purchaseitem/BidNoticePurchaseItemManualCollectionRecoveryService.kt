package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCompleteUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionFailureOrigin
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionFailureUseCase
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualStaleRecord
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadJobReadinessPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobReadinessQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime

/** PENDING ID snapshot을 조회한 뒤 transaction 밖에서 Airflow DAG 제출을 재시도한다. */
@Service
class BidNoticePurchaseItemManualCollectionTriggerRecoveryService(
    private val manualPort: BidNoticePurchaseItemManualCollectionPort,
    private val coordinator: BidNoticePurchaseItemManualTriggerCoordinator,
    private val clock: Clock,
) {
    private val batchSize = 50
    private val log = LoggerFactory.getLogger(BidNoticePurchaseItemManualCollectionTriggerRecoveryService::class.java)

    fun recoverPendingTriggers(): Int {
        val now = OffsetDateTime.now(clock)
        val requestIds =
            manualPort.findTriggerCandidateIds(
                now,
                now.minus(BidNoticePurchaseItemManualTriggerTransaction.SUBMISSION_TIMEOUT),
                batchSize,
            )
        requestIds.forEach(::trigger)
        return requestIds.size
    }

    private fun trigger(requestId: Long) {
        try {
            coordinator.submit(requestId)
        } catch (exception: RuntimeException) {
            AppLog.warn(
                log,
                "PURCHASE_ITEM_MANUAL_TRIGGER_RECOVERY_RETRY_PENDING",
                "Airflow 구매품목 수동 DAG 재제출에 실패했습니다. PENDING으로 다음 주기에 재시도합니다. requestId=$requestId",
                exception,
            )
        }
    }
}

/** stale PROCESSING 처리권을 공통 Job과 target 결과에 맞춰 복구한다. */
@Service
class BidNoticePurchaseItemManualCollectionProcessingRecoveryService(
    private val manualPort: BidNoticePurchaseItemManualCollectionPort,
    private val transaction: BidNoticePurchaseItemManualCollectionProcessingRecoveryTransaction,
    private val clock: Clock,
) {
    private val staleTimeout: Duration = Duration.ofMinutes(30)
    private val batchSize = 100

    fun recoverStaleProcessing(): Int {
        val candidates = manualPort.findStaleProcessing(OffsetDateTime.now(clock).minus(staleTimeout), batchSize)
        candidates.forEach(transaction::recoverStaleProcessing)
        return candidates.size
    }
}

@Service
class BidNoticePurchaseItemManualCollectionProcessingRecoveryTransaction(
    private val manualPort: BidNoticePurchaseItemManualCollectionPort,
    private val collectionPort: BidNoticePurchaseItemCollectionPort,
    private val readinessPort: NaraSourcePayloadJobReadinessPort,
    private val completeUseCase: BidNoticePurchaseItemManualCollectionCompleteUseCase,
    private val failureUseCase: BidNoticePurchaseItemManualCollectionFailureUseCase,
    private val clock: Clock,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun recoverStaleProcessing(candidate: PurchaseItemManualStaleRecord) {
        val manual = manualPort.findByIdForUpdate(candidate.requestId) ?: return
        if (manual.status != BidNoticePurchaseItemManualCollectionStatus.PROCESSING ||
            manual.processingToken != candidate.processingToken
        ) {
            return
        }
        val readiness =
            readinessPort.findReadiness(
                NaraSourcePayloadJobReadinessQuery(manual.collectionRunId, NaraCollectionRunOperation.PURCHASE_ITEM),
            )
        if (readiness.pendingCount > 0) return
        if (readiness.failedCount > 0) {
            failureUseCase.fail(
                BidNoticePurchaseItemManualCollectionFailureCommand(
                    manual.requestId,
                    candidate.processingToken,
                    "PURCHASE_ITEM_MANUAL_JOB_FAILED",
                    "구매품목 수동 수집 원문 처리 Job이 최종 실패했습니다.",
                    BidNoticePurchaseItemManualCollectionFailureOrigin.SOURCE_JOB_RECOVERY,
                ),
            )
            return
        }
        val summary = collectionPort.findSummary(manual.collectionRunId)
        if (summary.missingTargetCount == 0L) {
            completeUseCase.complete(
                BidNoticePurchaseItemManualCollectionCompleteCommand(manual.requestId, candidate.processingToken),
            )
            return
        }
        check(manualPort.recoverPending(manual.requestId, candidate.processingToken, OffsetDateTime.now(clock))) {
            "stale 구매품목 수동 요청을 PENDING으로 복구할 수 없습니다. requestId=${manual.requestId}"
        }
    }
}
