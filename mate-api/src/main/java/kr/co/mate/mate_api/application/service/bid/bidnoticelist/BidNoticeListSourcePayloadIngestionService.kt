package kr.co.mate.mate_api.application.service.bid.bidnoticelist

import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeListSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.result.BidNoticeListSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.event.BidNoticeListSourcePayloadReceivedPayload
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

/**
 * Airflow가 전달한 나라장터 원본 응답을 멱등하게 저장한다.
 *
 * 동일한 requestKey가 여러 번 전달되어도 jOOQ의 ON CONFLICT DO NOTHING으로 기존 row를 정상 응답으로 반환한다.
 */
@Service
class BidNoticeListSourcePayloadIngestionService(
    private val repository: BidNoticeListSourcePayloadPort,
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val operationAcceptancePort: NaraCollectionRunOperationAcceptancePort,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) : BidNoticeListSourcePayloadIngestionUseCase {
    @Transactional
    override fun ingest(command: BidNoticeListSourcePayloadIngestCommand): BidNoticeListSourcePayloadIngestResult {
        validateCollectionRunContext(command)
        val queryType = command.queryType()

        val savedAt = OffsetDateTime.now(clock)
        val itemCount = command.calculateItemCount()
        val operationStatus = lockCollectionOperation(command)
        processingJobPort.findByRequestKeyIncludingDeleted(command.requestKey)?.let { existingJob ->
            return existingResult(existingJob, command)
        }

        if (operationStatus != null && operationStatus != NaraCollectionRunOperationStatus.PENDING) {
            throw MateException(
                GlobalErrorCode.INVALID_INPUT_VALUE,
                "완료된 수집 작업에는 새로운 공고 목록 원문 JSON을 접수할 수 없습니다. " +
                    "collectionRunId=${command.collectionRunId}, operationStatus=$operationStatus",
            )
        }

        val job = processingJobPort.insertIfAbsent(command.toJobInsertCommand(itemCount, savedAt, queryType))
        if (job.duplicate) {
            return existingResult(job, command)
        }

        val saved =
            repository.insertIfAbsent(
                command.toInsertCommand(
                    processingJobId = job.jobId,
                    itemCount = itemCount,
                    savedAt = savedAt,
                    zoneId = clock.zone,
                ),
            )

        validateExistingLogicalRequest(saved, command)
        validateConsistency(job, saved, command)

        publishSourcePayloadReceived(job.jobId)

        return saved.toIngestResult(job)
    }

    private fun lockCollectionOperation(command: BidNoticeListSourcePayloadIngestCommand): NaraCollectionRunOperationStatus? =
        command.collectionRunId?.let { collectionRunId ->
            operationAcceptancePort.lockForPayloadIngestion(
                collectionRunId = collectionRunId,
                operation = NaraCollectionRunOperation.BID_NOTICE_LIST,
            )
        }

    private fun existingResult(
        job: NaraSourcePayloadJobInsertResult,
        command: BidNoticeListSourcePayloadIngestCommand,
    ): BidNoticeListSourcePayloadIngestResult {
        if (job.deletedAt != null) {
            throw MateException(
                NaraSourcePayloadErrorCode.DELETED_REQUEST_KEY_REUSE_NOT_ALLOWED,
                "삭제된 공고 목록 원문 처리 Job의 requestKey는 재사용할 수 없습니다. requestKey=${command.requestKey}",
            )
        }
        if (
            job.payloadType != NaraSourcePayloadType.BID_NOTICE_LIST ||
            job.requestKey != command.requestKey ||
            job.collectionRunId != command.collectionRunId ||
            job.collectionOperation != command.collectionOperation ||
            job.businessType != command.operation.bidType ||
            job.queryType != command.queryType() ||
            job.pageNo != command.positivePageNoOrNull()
        ) {
            consistencyError("기존 공고 목록 원문 처리 Job이 요청과 일치하지 않습니다. jobId=${job.jobId}")
        }

        val saved =
            repository.findByProcessingJobId(job.jobId)
                ?: consistencyError("기존 공고 목록 원문 처리 Job과 연결된 원문 JSON을 찾을 수 없습니다. jobId=${job.jobId}")
        validateExistingLogicalRequest(saved, command)
        validateConsistency(job.copy(duplicate = true), saved, command)
        return saved.toIngestResult(job.copy(duplicate = true))
    }

    private fun validateConsistency(
        job: NaraSourcePayloadJobInsertResult,
        saved: BidNoticeListSourcePayloadResult,
        command: BidNoticeListSourcePayloadIngestCommand,
    ) {
        if (
            saved.processingJobId != job.jobId ||
            saved.requestKey != job.requestKey ||
            saved.requestKey != command.requestKey ||
            job.businessType != command.operation.bidType ||
            saved.sourceOperation != command.operation.name ||
            saved.itemCount != job.itemCount ||
            saved.duplicate != job.duplicate
        ) {
            consistencyError(
                "공고 목록 원문 처리 Job과 원문 JSON의 신규·중복 결과가 일치하지 않습니다. " +
                    "jobId=${job.jobId}, sourcePayloadId=${saved.id}",
            )
        }
    }

    private fun validateExistingLogicalRequest(
        saved: BidNoticeListSourcePayloadResult,
        command: BidNoticeListSourcePayloadIngestCommand,
    ) {
        if (
            saved.collectionRunId != command.collectionRunId ||
            saved.collectionOperation != command.collectionOperation ||
            saved.source != command.source ||
            saved.sourceOperation != command.operation.name ||
            saved.collectionMode != command.collectionMode.name ||
            saved.requestParams != command.requestParams
        ) {
            consistencyError("기존 공고 목록 원문 JSON이 현재 논리 요청과 일치하지 않습니다. sourcePayloadId=${saved.id}")
        }
    }

    /**
     * 신규 payload만 commit 이후 정규화 대상으로 전달한다.
     * 중복 요청은 이미 처리 중이거나 처리된 payload이므로 이벤트를 재발행하지 않는다.
     */
    private fun publishSourcePayloadReceived(jobId: Long) {
        eventPublisher.publishEvent(
            MateEvent.create(
                payload = BidNoticeListSourcePayloadReceivedPayload(jobId),
                clock = clock,
            ),
        )
    }

    /**
     * 수집 실행 정보는 실행 ID와 작업 이름이 함께 있어야 의미가 있다.
     * 공고 목록 원문 JSON 저장 API에서는 BID_NOTICE_LIST 작업만 허용한다.
     */
    private fun validateCollectionRunContext(command: BidNoticeListSourcePayloadIngestCommand) {
        val hasRunId = command.collectionRunId != null
        val hasOperation = command.collectionOperation != null

        if (hasRunId != hasOperation) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "collectionRunId와 collectionOperation은 함께 전달해야 합니다.")
        }
        if (command.collectionOperation != null && command.collectionOperation != NaraCollectionRunOperation.BID_NOTICE_LIST) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "공고 목록 원문 JSON 저장은 BID_NOTICE_LIST 작업만 허용합니다.")
        }
        if (hasRunId && command.positivePageNoOrNull() == null) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "수집 실행 공고 목록 원문 JSON의 pageNo는 1 이상의 정수여야 합니다.")
        }
    }

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
