package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.baseamount.event.BidNoticeBaseAmountSourcePayloadReceivedPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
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

/** 기초금액 공통 Job과 원문을 같은 transaction에서 멱등하게 접수한다. */
@Service
class BidNoticeBaseAmountSourcePayloadIngestionService(
    private val sourcePayloadPort: BidNoticeBaseAmountSourcePayloadPort,
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val operationAcceptancePort: NaraCollectionRunOperationAcceptancePort,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) : BidNoticeBaseAmountSourcePayloadIngestionUseCase {
    @Transactional
    override fun ingest(command: BidNoticeBaseAmountSourcePayloadIngestCommand): BidNoticeBaseAmountSourcePayloadIngestResult {
        validateCommand(command)
        val savedAt = OffsetDateTime.now(clock)
        val operationStatus =
            operationAcceptancePort.lockForPayloadIngestion(
                command.collectionRunId,
                NaraCollectionRunOperation.BASE_AMOUNT,
            )
        processingJobPort.findByRequestKeyIncludingDeleted(command.requestKey)?.let { existing ->
            return existingResult(existing, command)
        }
        if (operationStatus != NaraCollectionRunOperationStatus.PENDING) {
            invalidInput(
                "완료된 수집 작업에는 새로운 기초금액 원문 JSON을 접수할 수 없습니다. " +
                    "collectionRunId=${command.collectionRunId}, operationStatus=$operationStatus",
            )
        }

        val job = processingJobPort.insertIfAbsent(command.toJobInsertCommand(savedAt))
        if (job.duplicate) return existingResult(job, command)
        val saved = sourcePayloadPort.insert(command.toInsertCommand(job.jobId, savedAt))
        validateConsistency(job, saved, command)
        eventPublisher.publishEvent(MateEvent.create(BidNoticeBaseAmountSourcePayloadReceivedPayload(job.jobId), clock))
        return saved.toIngestResult(job)
    }

    private fun existingResult(
        job: NaraSourcePayloadJobInsertResult,
        command: BidNoticeBaseAmountSourcePayloadIngestCommand,
    ): BidNoticeBaseAmountSourcePayloadIngestResult {
        if (job.deletedAt != null) {
            throw MateException(
                NaraSourcePayloadErrorCode.DELETED_REQUEST_KEY_REUSE_NOT_ALLOWED,
                "삭제된 기초금액 원문 처리 Job의 requestKey는 재사용할 수 없습니다. requestKey=${command.requestKey}",
            )
        }
        val saved =
            sourcePayloadPort.findByProcessingJobId(job.jobId)
                ?: consistencyError("기존 기초금액 Job과 연결된 원문을 찾을 수 없습니다. jobId=${job.jobId}")
        val duplicate = job.copy(duplicate = true)
        validateConsistency(duplicate, saved, command)
        return saved.toIngestResult(duplicate)
    }

    private fun validateConsistency(
        job: NaraSourcePayloadJobInsertResult,
        saved: BidNoticeBaseAmountSourcePayloadResult,
        command: BidNoticeBaseAmountSourcePayloadIngestCommand,
    ) {
        if (
            job.payloadType != NaraSourcePayloadType.BASE_AMOUNT ||
            job.collectionRunId != command.collectionRunId ||
            job.collectionOperation != command.collectionOperation ||
            job.pageNo != command.pageNo ||
            saved.processingJobId != job.jobId ||
            saved.requestKey != command.requestKey ||
            saved.requestKey != job.requestKey ||
            saved.collectionRunId != command.collectionRunId ||
            saved.collectionOperation != NaraCollectionRunOperation.BASE_AMOUNT ||
            saved.sourceOperation != command.sourceOperation ||
            saved.requestScope != command.requestScope ||
            saved.targetBidNoticeId != command.targetBidNoticeId ||
            saved.requestedBidNtceNo != command.requestedBidNtceNo ||
            saved.requestedBidNtceOrd != command.requestedBidNtceOrd ||
            saved.requestParams != command.requestParams ||
            saved.itemCount != job.itemCount
        ) {
            consistencyError("기초금액 Job과 원문 연결이 일치하지 않습니다. jobId=${job.jobId}, sourcePayloadId=${saved.id}")
        }
    }

    private fun validateCommand(command: BidNoticeBaseAmountSourcePayloadIngestCommand) {
        if (command.collectionOperation != NaraCollectionRunOperation.BASE_AMOUNT) {
            invalidInput("기초금액 원문 저장은 BASE_AMOUNT 작업만 허용합니다.")
        }
        when (command.requestScope) {
            BidNoticeBaseAmountRequestScope.WINDOW -> {
                if (command.sourceOperation != BidNoticeBaseAmountSourceOperation.BASE_AMOUNT) {
                    invalidInput("WINDOW 범위에서는 BASE_AMOUNT 원문만 허용합니다.")
                }
                if (command.pageNo == null || command.pageNo <= 0) invalidInput("WINDOW 범위에서는 양수 pageNo가 필수입니다.")
                if (
                    command.targetBidNoticeId != null ||
                    command.requestedBidNtceNo != null ||
                    command.requestedBidNtceOrd != null
                ) {
                    invalidInput("WINDOW 범위에는 target 공고 식별값을 전달할 수 없습니다.")
                }
            }

            BidNoticeBaseAmountRequestScope.BID_NOTICE -> {
                if (
                    command.targetBidNoticeId == null ||
                    command.requestedBidNtceNo.isNullOrBlank() ||
                    command.requestedBidNtceOrd.isNullOrBlank()
                ) {
                    invalidInput("BID_NOTICE 범위에는 target 공고 ID, 공고번호와 차수가 필수입니다.")
                }
                if (command.pageNo != null) invalidInput("BID_NOTICE 범위에는 pageNo를 전달할 수 없습니다.")
            }
        }
    }

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
