package kr.co.mate.mate_api.application.service.bid.licenselimit

import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService
import kr.co.mate.mate_api.application.service.bid.licenselimit.event.BidNoticeLicenseLimitSourcePayloadReceivedPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraSourcePayloadErrorCode
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 면허제한 공통 처리 Job과 원문을 멱등하게 접수한다. */
@Service
class BidNoticeLicenseLimitSourcePayloadIngestionService(
    private val sourcePayloadPort: BidNoticeLicenseLimitSourcePayloadPort,
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val operationAcceptancePort: NaraCollectionRunOperationAcceptancePort,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
    private val fence: NaraRangeWriteFenceService,
) : BidNoticeLicenseLimitSourcePayloadIngestionUseCase {
    @Transactional
    override fun ingest(command: BidNoticeLicenseLimitSourcePayloadIngestCommand): BidNoticeLicenseLimitSourcePayloadIngestResult {
        validateCommand(command)
        val context = fence.beginForRun(command.collectionRunId, command.rangeOwnership, NaraCollectionRunOperation.LICENSE_LIMIT)
        val result = ingestCurrent(command)
        fence.verifyBeforeFinish(context)
        return result
    }

    /** 상위 owner 검산 뒤 기존 멱등 원문·job 저장을 수행하며 모든 반환은 바깥 마지막 검산을 거친다. */
    private fun ingestCurrent(command: BidNoticeLicenseLimitSourcePayloadIngestCommand): BidNoticeLicenseLimitSourcePayloadIngestResult {
        val savedAt = OffsetDateTime.now(clock)
        val operationStatus = lockCollectionOperation(command)
        processingJobPort.findByRequestKeyIncludingDeleted(command.requestKey)?.let { existingJob ->
            return existingResult(existingJob, command)
        }

        if (operationStatus != null && operationStatus != NaraCollectionRunOperationStatus.PENDING) {
            invalidInput(
                "완료된 수집 작업에는 새로운 면허제한 원문 JSON을 접수할 수 없습니다. " +
                    "collectionRunId=${command.collectionRunId}, operationStatus=$operationStatus",
            )
        }

        val job = processingJobPort.insertIfAbsent(command.toJobInsertCommand(savedAt))
        if (job.duplicate) return existingResult(job, command)

        val saved =
            sourcePayloadPort.insert(
                command.toInsertCommand(
                    processingJobId = job.jobId,
                    savedAt = savedAt,
                    zoneId = clock.zone,
                ),
            )
        validateConsistency(job, saved, command)
        eventPublisher.publishEvent(MateEvent.create(BidNoticeLicenseLimitSourcePayloadReceivedPayload(job.jobId), clock))
        return saved.toIngestResult(job)
    }

    private fun lockCollectionOperation(command: BidNoticeLicenseLimitSourcePayloadIngestCommand): NaraCollectionRunOperationStatus? =
        command.collectionRunId?.let { collectionRunId ->
            operationAcceptancePort.lockForPayloadIngestion(collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT)
        }

    private fun existingResult(
        job: NaraSourcePayloadJobInsertResult,
        command: BidNoticeLicenseLimitSourcePayloadIngestCommand,
    ): BidNoticeLicenseLimitSourcePayloadIngestResult {
        if (job.deletedAt != null) {
            throw MateException(
                NaraSourcePayloadErrorCode.DELETED_REQUEST_KEY_REUSE_NOT_ALLOWED,
                "삭제된 면허제한 원문 처리 Job의 requestKey는 재사용할 수 없습니다. requestKey=${command.requestKey}",
            )
        }
        if (
            job.payloadType != NaraSourcePayloadType.LICENSE_LIMIT ||
            job.requestKey != command.requestKey ||
            job.collectionRunId != command.collectionRunId ||
            job.collectionOperation != command.collectionOperation ||
            job.pageNo != command.positivePageNoOrNull()
        ) {
            consistencyError("기존 면허제한 원문 처리 Job이 요청과 일치하지 않습니다. jobId=${job.jobId}")
        }

        val saved =
            sourcePayloadPort.findByProcessingJobId(job.jobId)
                ?: consistencyError("기존 면허제한 원문 처리 Job과 연결된 원문을 찾을 수 없습니다. jobId=${job.jobId}")
        val duplicateJob = job.copy(duplicate = true)
        validateConsistency(duplicateJob, saved, command)
        return saved.toIngestResult(duplicateJob)
    }

    private fun validateConsistency(
        job: NaraSourcePayloadJobInsertResult,
        saved: BidNoticeLicenseLimitSourcePayloadResult,
        command: BidNoticeLicenseLimitSourcePayloadIngestCommand,
    ) {
        if (
            job.payloadType != NaraSourcePayloadType.LICENSE_LIMIT ||
            saved.processingJobId != job.jobId ||
            saved.requestKey != job.requestKey ||
            saved.requestKey != command.requestKey ||
            saved.collectionRunId != command.collectionRunId ||
            saved.collectionOperation != command.collectionOperation ||
            saved.requestScope != command.requestScope ||
            saved.bidNtceNo != command.bidNtceNo ||
            saved.bidNtceOrd != command.bidNtceOrd ||
            saved.requestParams != command.requestParams ||
            saved.itemCount != job.itemCount
        ) {
            consistencyError(
                "면허제한 원문 처리 Job과 원문 연결이 일치하지 않습니다. " +
                    "jobId=${job.jobId}, sourcePayloadId=${saved.id}",
            )
        }
    }

    private fun validateCommand(command: BidNoticeLicenseLimitSourcePayloadIngestCommand) {
        if (command.requestScope == BidNoticeLicenseLimitRequestScope.BID_NOTICE) {
            requireNotBlank(command.bidNtceNo, "requestScope가 BID_NOTICE이면 bidNtceNo는 필수입니다.")
            requireNotBlank(command.bidNtceOrd, "requestScope가 BID_NOTICE이면 bidNtceOrd는 필수입니다.")
        }

        val hasRunId = command.collectionRunId != null
        val hasOperation = command.collectionOperation != null
        if (command.requestScope == BidNoticeLicenseLimitRequestScope.WINDOW && (!hasRunId || !hasOperation)) {
            invalidInput("requestScope가 WINDOW이면 collectionRunId와 collectionOperation은 필수입니다.")
        }
        if (command.requestScope == BidNoticeLicenseLimitRequestScope.WINDOW && command.positivePageNoOrNull() == null) {
            invalidInput("requestScope가 WINDOW이면 pageNo는 1 이상의 정수여야 합니다.")
        }
        if (hasRunId != hasOperation) invalidInput("collectionRunId와 collectionOperation은 함께 전달해야 합니다.")
        if (command.collectionOperation != null && command.collectionOperation != NaraCollectionRunOperation.LICENSE_LIMIT) {
            invalidInput("면허제한 원문 JSON 저장은 LICENSE_LIMIT 작업만 허용합니다.")
        }
    }

    private fun requireNotBlank(
        value: String?,
        message: String,
    ) {
        if (value.isNullOrBlank()) invalidInput(message)
    }

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
