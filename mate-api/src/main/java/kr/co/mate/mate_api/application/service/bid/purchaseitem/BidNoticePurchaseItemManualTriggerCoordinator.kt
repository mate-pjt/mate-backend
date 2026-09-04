package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditFailureReason
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionTriggerPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.ManualCollectionTriggerPermanentException
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.ManualCollectionTriggerTransientException
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualTriggerSubmission
import kr.co.mate.mate_api.application.service.adminaudit.AdminAuditEventRecorder
import kr.co.mate.mate_api.application.service.adminaudit.toAdminAuditContext
import kr.co.mate.mate_api.application.service.bid.collectionrun.NaraCollectionRunOperationPublicationCoordinator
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

/** 한 작업자만 수동 수집 요청을 Airflow에 제출하게 하고, 제출 결과는 외부 호출과 분리해 저장한다. */
@Service
class BidNoticePurchaseItemManualTriggerCoordinator(
    private val transaction: BidNoticePurchaseItemManualTriggerTransaction,
    private val triggerPort: BidNoticePurchaseItemManualCollectionTriggerPort,
    private val clock: Clock,
) {
    private val retryDelay = Duration.ofMinutes(1)

    /**
     * 현재 처리 권한을 얻은 수동 요청을 Airflow에 제출하고 그 결과를 별도 작업 단위로 저장한다.
     *
     * @param requestId 제출을 시도할 구매품목 수동 요청 ID
     * @return 이번 호출이 제출 소유권을 얻어 외부 호출 또는 실패 처리를 수행했으면 `true`, 아니면 `false`
     */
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
    private val operationPublicationCoordinator: NaraCollectionRunOperationPublicationCoordinator,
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

    /**
     * 영구 제출 실패의 현재 소유권을 재검증하고 수동 요청과 수집 작업을 실패로 닫는다.
     *
     * Airflow 작업이 시작되지 않아 공고별 실제 수집 기록도 없다면 사용자 공개 여부는 바뀌지 않는다.
     *
     * @param submission 제출 권한을 얻을 때 확인한 요청 ID, 요청 차례, 제출 권한값
     * @param statusCode Airflow가 반환한 영구 실패 HTTP 상태 코드
     * @param failedAt 외부 제출 실패를 확정할 기준 시각
     */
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
        // Airflow 작업을 시작하지 못한 실패는 수집 작업만 닫고, 공고별 실제 시도가 없으므로 공개 여부는 바꾸지 않는다.
        operationPublicationCoordinator.failAndProject(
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
