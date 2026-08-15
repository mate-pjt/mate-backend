package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditFailureReason
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionFailCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionStaleRecord
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobStateResult
import kr.co.mate.mate_api.application.service.adminaudit.AdminAuditEventRecorder
import kr.co.mate.mate_api.application.service.adminaudit.toAdminAuditContext
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime

/** 30분 동안 끝나지 않은 수동 요청을 작은 독립 transaction으로 정합화한다. */
@Service
class BidNoticeBaseAmountManualCollectionRecoveryService(
    private val manualCollectionPort: BidNoticeBaseAmountManualCollectionPort,
    private val recoveryTransaction: BidNoticeBaseAmountManualCollectionRecoveryTransaction,
    private val clock: Clock,
) {
    fun recover(): Int {
        val startedBefore = OffsetDateTime.now(clock).minus(STALE_TIMEOUT)
        val candidates = manualCollectionPort.findStaleProcessing(startedBefore, RECOVERY_BATCH_SIZE)
        candidates.forEach(recoveryTransaction::recover)
        return candidates.size
    }

    private companion object {
        private val STALE_TIMEOUT = Duration.ofMinutes(30)
        private const val RECOVERY_BATCH_SIZE = 100
    }
}

/** stale 후보 한 건의 잠금 순서와 terminal 결과 전이를 소유한다. */
@Service
class BidNoticeBaseAmountManualCollectionRecoveryTransaction(
    private val manualCollectionPort: BidNoticeBaseAmountManualCollectionPort,
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val operationAcceptancePort: NaraCollectionRunOperationAcceptancePort,
    private val collectionRunPort: NaraCollectionRunPort,
    private val auditRecorder: AdminAuditEventRecorder,
    private val clock: Clock,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun recover(candidate: BidNoticeBaseAmountManualCollectionStaleRecord) {
        if (candidate.processingJobId == null) {
            recoverWithoutJob(candidate)
        } else {
            recoverWithJob(candidate)
        }
    }

    private fun recoverWithoutJob(candidate: BidNoticeBaseAmountManualCollectionStaleRecord) {
        val manual = manualCollectionPort.findByIdForUpdate(candidate.requestId) ?: return
        if (
            manual.status != BidNoticeBaseAmountManualCollectionStatus.PROCESSING ||
            manual.processingToken != candidate.processingToken ||
            manual.processingJobId != null
        ) {
            return
        }
        val operationStatus =
            operationAcceptancePort.lockForPayloadIngestion(
                manual.collectionRunId,
                NaraCollectionRunOperation.BASE_AMOUNT,
            )
        if (operationStatus != NaraCollectionRunOperationStatus.PENDING) {
            consistencyError("Job이 없는 stale 수동 요청의 Collection Run operation이 terminal 상태입니다.")
        }
        check(
            manualCollectionPort.recoverPending(
                requestId = manual.requestId,
                processingToken = candidate.processingToken,
                updatedAt = OffsetDateTime.now(clock),
            ),
        ) {
            "Job이 없는 stale 수동 요청을 PENDING으로 복구할 수 없습니다. requestId=${manual.requestId}"
        }
    }

    private fun recoverWithJob(candidate: BidNoticeBaseAmountManualCollectionStaleRecord) {
        val jobId = candidate.processingJobId ?: return
        val job =
            processingJobPort.findStateForUpdate(jobId)
                ?: consistencyError("stale 수동 요청과 연결된 Job을 찾을 수 없습니다. jobId=$jobId")
        val manual =
            manualCollectionPort.findByProcessingJobIdForUpdate(jobId)
                ?: consistencyError("stale Job과 연결된 수동 요청을 찾을 수 없습니다. jobId=$jobId")
        if (manual.requestId != candidate.requestId || manual.processingToken != candidate.processingToken) return
        if (
            manual.collectionRunId != job.collectionRunId ||
            job.collectionOperation != NaraCollectionRunOperation.BASE_AMOUNT
        ) {
            consistencyError("stale 수동 요청과 Job의 Collection Run 또는 operation이 일치하지 않습니다.")
        }
        when (job.status) {
            NaraSourcePayloadJobStatus.RECEIVED,
            NaraSourcePayloadJobStatus.PROCESSING,
            NaraSourcePayloadJobStatus.RETRY_WAIT,
            -> Unit

            NaraSourcePayloadJobStatus.FAILED -> fail(manual, job)

            NaraSourcePayloadJobStatus.PROCESSED,
            NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED,
            -> complete(manual, job)
        }
    }

    private fun complete(
        manual: BidNoticeBaseAmountManualCollectionRecord,
        job: NaraSourcePayloadJobStateResult,
    ) {
        validateItemCount(job)
        val status =
            when {
                job.succeededItemCount > 0 -> BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED
                job.succeededItemCount == 0 &&
                    job.failedItemCount == 0 &&
                    job.excludedItemCount == job.itemCount ->
                    BidNoticeBaseAmountManualCollectionStatus.NO_DATA

                else -> consistencyError("terminal Job 처리 건수로 수동 요청 결과를 판정할 수 없습니다. jobId=${job.jobId}")
            }
        val completedAt = OffsetDateTime.now(clock)
        check(
            manualCollectionPort.complete(
                BidNoticeBaseAmountManualCollectionCompleteCommand(
                    requestId = manual.requestId,
                    processingJobId = job.jobId,
                    status = status,
                    completedAt = completedAt,
                ),
            ),
        ) {
            "stale 수동 요청을 완료 상태로 정합화할 수 없습니다. requestId=${manual.requestId}"
        }
        collectionRunPort.completeOperation(
            NaraCollectionRunOperationCompleteSaveCommand(
                collectionRunId = manual.collectionRunId,
                operation = NaraCollectionRunOperation.BASE_AMOUNT,
                completedAt = completedAt,
            ),
        )
        auditRecorder.recordTerminal(manual.toAdminAuditContext(), AdminAuditResult.COMPLETED, null, completedAt)
    }

    private fun fail(
        manual: BidNoticeBaseAmountManualCollectionRecord,
        job: NaraSourcePayloadJobStateResult,
    ) {
        val completedAt = OffsetDateTime.now(clock)
        val message = job.errorMessage?.takeIf(String::isNotBlank) ?: "수동 수집 원문 처리 Job이 최종 실패했습니다."
        check(
            manualCollectionPort.fail(
                BidNoticeBaseAmountManualCollectionFailCommand(
                    requestId = manual.requestId,
                    processingJobId = job.jobId,
                    errorCode = STALE_JOB_FAILED_CODE,
                    errorMessage = message,
                    completedAt = completedAt,
                ),
            ),
        ) {
            "stale 수동 요청을 실패 상태로 정합화할 수 없습니다. requestId=${manual.requestId}"
        }
        collectionRunPort.failOperation(
            NaraCollectionRunOperationFailureSaveCommand(
                collectionRunId = manual.collectionRunId,
                operation = NaraCollectionRunOperation.BASE_AMOUNT,
                errorCode = STALE_JOB_FAILED_CODE,
                errorMessage = message,
                failedAt = completedAt,
            ),
        )
        auditRecorder.recordTerminal(
            manual.toAdminAuditContext(),
            AdminAuditResult.FAILED,
            AdminAuditFailureReason.STALE_SOURCE_JOB_FAILED,
            completedAt,
        )
    }

    private fun validateItemCount(job: NaraSourcePayloadJobStateResult) {
        if (job.itemCount != job.succeededItemCount + job.failedItemCount + job.excludedItemCount) {
            consistencyError("stale 수동 요청 Job의 item 처리 건수 등식이 일치하지 않습니다. jobId=${job.jobId}")
        }
    }

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        private const val STALE_JOB_FAILED_CODE = "MANUAL_STALE_JOB_FAILED"
    }
}
