package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditFailureReason
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionTriggerPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.ManualCollectionTriggerPermanentException
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.ManualCollectionTriggerTransientException
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualTriggerSubmission
import kr.co.mate.mate_api.application.service.adminaudit.AdminAuditEventRecorder
import kr.co.mate.mate_api.application.service.adminaudit.toAdminAuditContext
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualTriggerStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** DB submission claim과 Airflow HTTP 호출을 분리해 generation별 DAG 제출을 조정한다. */
@Service
class BidNoticePurchaseItemManualTriggerCoordinator(
    private val transaction: BidNoticePurchaseItemManualTriggerTransaction,
    private val triggerPort: BidNoticePurchaseItemManualCollectionTriggerPort,
    private val clock: Clock,
) {
    private val retryDelay = Duration.ofMinutes(1)

    fun submit(requestId: Long): Boolean {
        val claimedAt = OffsetDateTime.now(clock)
        val submission = transaction.claim(requestId, claimedAt) ?: return false
        try {
            triggerPort.trigger(submission.requestId, submission.triggerGeneration)
        } catch (_: ManualCollectionTriggerTransientException) {
            val failedAt = OffsetDateTime.now(clock)
            transaction.markTransientFailure(submission, failedAt, failedAt.plus(retryDelay))
            return true
        } catch (exception: ManualCollectionTriggerPermanentException) {
            transaction.markPermanentFailure(submission, exception.statusCode, OffsetDateTime.now(clock))
            return true
        }
        transaction.markSubmitted(submission, OffsetDateTime.now(clock))
        return true
    }
}

@Service
class BidNoticePurchaseItemManualTriggerTransaction(
    private val manualPort: BidNoticePurchaseItemManualCollectionPort,
    private val runPort: NaraCollectionRunPort,
    private val auditRecorder: AdminAuditEventRecorder,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun claim(
        requestId: Long,
        claimedAt: OffsetDateTime,
    ): PurchaseItemManualTriggerSubmission? =
        manualPort.claimTriggerSubmission(requestId, UUID.randomUUID(), claimedAt, claimedAt.minus(SUBMISSION_TIMEOUT))

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun markSubmitted(
        submission: PurchaseItemManualTriggerSubmission,
        submittedAt: OffsetDateTime,
    ) {
        manualPort.markTriggerSubmitted(submission, submittedAt)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun markTransientFailure(
        submission: PurchaseItemManualTriggerSubmission,
        failedAt: OffsetDateTime,
        nextRetryAt: OffsetDateTime,
    ) {
        manualPort.markTriggerTransientFailure(submission, nextRetryAt, failedAt)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun markPermanentFailure(
        submission: PurchaseItemManualTriggerSubmission,
        statusCode: Int,
        failedAt: OffsetDateTime,
    ) {
        val manual = manualPort.findByIdForUpdate(submission.requestId) ?: return
        if (manual.status != BidNoticePurchaseItemManualCollectionStatus.PENDING ||
            manual.triggerGeneration != submission.triggerGeneration ||
            manual.triggerAttemptCount != submission.triggerAttemptCount ||
            manual.triggerStatus != BidNoticePurchaseItemManualTriggerStatus.SUBMITTING ||
            manual.triggerSubmissionToken != submission.submissionToken
        ) {
            return
        }
        val errorCode = "AIRFLOW_TRIGGER_REJECTED_$statusCode"
        val errorMessage = "Airflow가 구매품목 수동 DAG 제출을 영구 거부했습니다. status=$statusCode"
        runPort.failOperation(
            NaraCollectionRunOperationFailureSaveCommand(
                manual.collectionRunId,
                NaraCollectionRunOperation.PURCHASE_ITEM,
                errorCode,
                errorMessage,
                failedAt,
            ),
        )
        check(manualPort.markTriggerPermanentFailure(submission, errorCode, errorMessage, failedAt)) {
            "현재 Airflow 제출 소유권으로 수동 요청을 실패 처리할 수 없습니다. requestId=${submission.requestId}"
        }
        auditRecorder.recordTerminal(
            manual.toAdminAuditContext(),
            AdminAuditResult.FAILED,
            AdminAuditFailureReason.AIRFLOW_TRIGGER_REJECTED,
            failedAt,
        )
    }

    companion object {
        val SUBMISSION_TIMEOUT: Duration = Duration.ofMinutes(5)
    }
}
