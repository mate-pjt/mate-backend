package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.BidNoticeParticipationRegionSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService
import kr.co.mate.mate_api.application.service.bid.participationregion.event.BidNoticeParticipationRegionSourcePayloadReceivedPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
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
 * 참가가능지역 원문 JSON을 멱등하게 저장하는 application service다.
 *
 * 신규 저장 데이터만 commit 이후 이벤트로 넘기고, 정규화 자체는 공통 비동기 Job 실행 흐름이 담당한다.
 */
@Service
class BidNoticeParticipationRegionSourcePayloadIngestionService(
    private val sourcePayloadPort: BidNoticeParticipationRegionSourcePayloadPort,
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val operationAcceptancePort: NaraCollectionRunOperationAcceptancePort,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
    private val fence: NaraRangeWriteFenceService,
) : BidNoticeParticipationRegionSourcePayloadIngestionUseCase {
    /**
     * 같은 requestKey가 이미 저장되어 있으면 기존 저장 결과를 반환하고, 신규 저장이면 정규화 이벤트를 발행한다.
     */
    @Transactional
    override fun ingest(
        command: BidNoticeParticipationRegionSourcePayloadIngestCommand,
    ): BidNoticeParticipationRegionSourcePayloadIngestResult {
        validateCommand(command)
        val context = fence.beginForRun(command.collectionRunId, command.rangeOwnership, NaraCollectionRunOperation.PARTICIPATION_REGION)
        val result = ingestCurrent(command)
        fence.verifyBeforeFinish(context)
        return result
    }

    /** 동일 owner의 상위 잠금 뒤 원문·job을 저장하며 중복 반환도 마지막 처리권 검산을 생략하지 않는다. */
    private fun ingestCurrent(
        command: BidNoticeParticipationRegionSourcePayloadIngestCommand,
    ): BidNoticeParticipationRegionSourcePayloadIngestResult {
        val savedAt = now()
        val operationStatus = lockCollectionOperation(command)
        processingJobPort.findByRequestKeyIncludingDeleted(command.requestKey)?.let { existing ->
            return existingResult(existing, command)
        }
        if (operationStatus != null && operationStatus != NaraCollectionRunOperationStatus.PENDING) {
            throw MateException(
                GlobalErrorCode.INVALID_INPUT_VALUE,
                "완료된 수집 작업에는 새로운 참가가능지역 원문 JSON을 접수할 수 없습니다. " +
                    "collectionRunId=${command.collectionRunId}, operationStatus=$operationStatus",
            )
        }

        val job = processingJobPort.insertIfAbsent(command.toJobInsertCommand(savedAt))
        if (job.deletedAt != null) {
            throw MateException(
                NaraSourcePayloadErrorCode.DELETED_REQUEST_KEY_REUSE_NOT_ALLOWED,
                "삭제된 참가가능지역 원문 처리 Job의 requestKey는 재사용할 수 없습니다. requestKey=${command.requestKey}",
            )
        }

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

        publishParticipationRegionReceived(job.jobId)

        return saved.toIngestResult(job)
    }

    private fun lockCollectionOperation(
        command: BidNoticeParticipationRegionSourcePayloadIngestCommand,
    ): NaraCollectionRunOperationStatus? =
        command.collectionRunId?.let {
            operationAcceptancePort.lockForPayloadIngestion(it, NaraCollectionRunOperation.PARTICIPATION_REGION)
        }

    private fun existingResult(
        job: NaraSourcePayloadJobInsertResult,
        command: BidNoticeParticipationRegionSourcePayloadIngestCommand,
    ): BidNoticeParticipationRegionSourcePayloadIngestResult {
        if (job.deletedAt != null) {
            throw MateException(
                NaraSourcePayloadErrorCode.DELETED_REQUEST_KEY_REUSE_NOT_ALLOWED,
                "삭제된 참가가능지역 원문 처리 Job의 requestKey는 재사용할 수 없습니다. requestKey=${command.requestKey}",
            )
        }
        val saved =
            sourcePayloadPort.findByProcessingJobId(job.jobId)
                ?: consistencyError("기존 참가가능지역 원문 처리 Job과 연결된 원문 JSON을 찾을 수 없습니다. jobId=${job.jobId}")
        val duplicateJob = job.copy(duplicate = true)
        validateConsistency(duplicateJob, saved, command)
        return saved.toIngestResult(duplicateJob)
    }

    private fun validateConsistency(
        job: NaraSourcePayloadJobInsertResult,
        saved: BidNoticeParticipationRegionSourcePayloadResult,
        command: BidNoticeParticipationRegionSourcePayloadIngestCommand,
    ) {
        if (
            job.payloadType != NaraSourcePayloadType.PARTICIPATION_REGION ||
            job.requestKey != command.requestKey ||
            job.collectionRunId != command.collectionRunId ||
            job.collectionOperation != command.collectionOperation ||
            job.pageNo != command.positivePageNoOrNull() ||
            saved.processingJobId != job.jobId ||
            saved.requestKey != job.requestKey ||
            saved.requestScope != command.requestScope ||
            saved.collectionRunId != command.collectionRunId ||
            saved.collectionOperation != command.collectionOperation ||
            saved.bidNtceNo != command.bidNtceNo ||
            saved.bidNtceOrd != command.bidNtceOrd ||
            saved.requestParams != command.requestParams ||
            saved.itemCount != job.itemCount
        ) {
            consistencyError(
                "참가가능지역 원문 처리 Job과 원문 연결이 일치하지 않습니다. " +
                    "jobId=${job.jobId}, sourcePayloadId=${saved.id}",
            )
        }
    }

    /**
     * 신규 저장 데이터만 commit 이후 정규화 대상으로 전달한다.
     */
    private fun publishParticipationRegionReceived(jobId: Long) {
        eventPublisher.publishEvent(
            MateEvent.create(
                payload = BidNoticeParticipationRegionSourcePayloadReceivedPayload(jobId),
                clock = clock,
            ),
        )
    }

    /**
     * 단건 조회와 window 조회는 원문 JSON 저장 row의 기준 공고번호 요구사항이 다르다.
     */
    private fun validateCommand(command: BidNoticeParticipationRegionSourcePayloadIngestCommand) {
        if (command.requestScope == BidNoticeParticipationRegionRequestScope.BID_NOTICE) {
            requireNotBlank(command.bidNtceNo, "requestScope가 BID_NOTICE이면 bidNtceNo는 필수입니다.")
            requireNotBlank(command.bidNtceOrd, "requestScope가 BID_NOTICE이면 bidNtceOrd는 필수입니다.")
        }

        val hasRunId = command.collectionRunId != null
        val hasOperation = command.collectionOperation != null
        if (command.requestScope == BidNoticeParticipationRegionRequestScope.WINDOW && (!hasRunId || !hasOperation)) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "requestScope가 WINDOW이면 collectionRunId와 collectionOperation은 필수입니다.")
        }
        if (command.requestScope == BidNoticeParticipationRegionRequestScope.WINDOW && command.positivePageNoOrNull() == null) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "requestScope가 WINDOW이면 pageNo는 1 이상의 정수여야 합니다.")
        }
        if (hasRunId != hasOperation) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "collectionRunId와 collectionOperation은 함께 전달해야 합니다.")
        }
        if (command.collectionOperation != null && command.collectionOperation != NaraCollectionRunOperation.PARTICIPATION_REGION) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "참가가능지역 원문 JSON 저장은 PARTICIPATION_REGION 작업만 허용합니다.")
        }
    }

    private fun requireNotBlank(
        value: String?,
        message: String,
    ) {
        if (value.isNullOrBlank()) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
        }
    }

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
