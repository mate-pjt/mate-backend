package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultFinalizationContextPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSourcePayloadIngestionPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultLogicalPageQuery
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultLockedTarget
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultSourcePayloadRecord
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.bidresult.event.BidNoticeResultSourcePayloadReceivedPayload
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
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

/** BID_RESULT raw page, 공통 Job과 direct target page 수신 상태를 한 transaction에서 접수한다. */
@Service
class BidNoticeResultSourcePayloadIngestionService(
    private val operationPort: NaraCollectionRunOperationAcceptancePort,
    private val contextPort: BidNoticeResultFinalizationContextPort,
    private val ingestionPort: BidNoticeResultSourcePayloadIngestionPort,
    private val sourcePort: BidNoticeResultSourcePayloadPort,
    private val jobPort: NaraSourcePayloadProcessingJobPort,
    private val validator: BidNoticeResultSourcePayloadIngestionValidator,
    private val itemCounter: BidNoticeResultRawItemCounter,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
    private val fence: NaraRangeWriteFenceService,
) : BidNoticeResultSourcePayloadIngestionUseCase {
    @Transactional
    override fun ingest(command: BidNoticeResultSourcePayloadIngestCommand): BidNoticeResultSourcePayloadIngestResult {
        validator.validate(command)
        val context = fence.beginForRun(command.collectionRunId, command.rangeOwnership, NaraCollectionRunOperation.BID_RESULT)
        val result = ingestCurrent(command)
        fence.verifyBeforeFinish(context)
        return result
    }

    private fun ingestCurrent(command: BidNoticeResultSourcePayloadIngestCommand): BidNoticeResultSourcePayloadIngestResult {
        val acceptedAt = OffsetDateTime.now(clock)
        val operationStatus = operationPort.lockForPayloadIngestion(command.collectionRunId, NaraCollectionRunOperation.BID_RESULT)
        val target = lockAndValidateTarget(command)

        jobPort.findByRequestKeyIncludingDeleted(command.requestKey)?.let { return existing(it, command, target) }
        rejectExistingLogicalPage(command)
        if (operationStatus != NaraCollectionRunOperationStatus.PENDING) {
            invalidInput("PENDING BID_RESULT operation에만 새로운 원문을 접수할 수 있습니다. status=$operationStatus")
        }
        if (target != null && target.outcome != PENDING) {
            conflict("PENDING BID_RESULT target에만 새로운 page를 접수할 수 있습니다. outcome=${target.outcome}")
        }
        validatePageOrder(command, target)

        val rawItemCount = itemCounter.count(command.payloadJson)
        val job = jobPort.insertIfAbsent(command.toJobInsertCommand(rawItemCount, acceptedAt))
        if (job.duplicate) return existing(job, command, target)

        establishExpectedPageCount(command, target, acceptedAt)
        val source = ingestionPort.insert(command.toSourceInsertCommand(job.jobId, rawItemCount, acceptedAt))
        validateStored(job, source, command)
        if (target != null) {
            ingestionPort.markSourceReceivedIfComplete(target.id, requireNotNull(command.targetPageCount), acceptedAt)
        }
        eventPublisher.publishEvent(MateEvent.create(BidNoticeResultSourcePayloadReceivedPayload(job.jobId), clock))
        return source.toResult(job)
    }

    private fun lockAndValidateTarget(command: BidNoticeResultSourcePayloadIngestCommand): BidNoticeResultLockedTarget? {
        val targetId = command.targetId ?: return null
        val target = contextPort.findTargetForUpdate(targetId) ?: invalidInput("BID_RESULT direct target을 찾을 수 없습니다.")
        validator.validateTarget(command, target)
        return target
    }

    private fun rejectExistingLogicalPage(command: BidNoticeResultSourcePayloadIngestCommand) {
        val existing = ingestionPort.findLogicalPageIncludingDeleted(command.logicalPageQuery()) ?: return
        consistencyError(
            "같은 BID_RESULT 논리 page가 다른 requestKey 또는 삭제 이력으로 이미 존재합니다. " +
                "sourcePayloadId=${existing.id}",
        )
    }

    private fun validatePageOrder(
        command: BidNoticeResultSourcePayloadIngestCommand,
        target: BidNoticeResultLockedTarget?,
    ) {
        if (command.pageNo == 1) return
        if (command.requestScope == BidNoticeResultRequestScope.WINDOW) {
            if (!ingestionPort.hasActiveWindowFirstPage(command.logicalPageQuery())) {
                conflict("WINDOW BID_RESULT remaining page보다 page 1이 먼저 접수돼야 합니다.")
            }
            return
        }
        val expected = target?.expectedPayloadCount ?: conflict("BID_RESULT direct page 1이 target page 수를 먼저 확정해야 합니다.")
        if (expected != command.targetPageCount) conflict("BID_RESULT direct targetPageCount가 최초 page와 다릅니다.")
    }

    private fun establishExpectedPageCount(
        command: BidNoticeResultSourcePayloadIngestCommand,
        target: BidNoticeResultLockedTarget?,
        acceptedAt: OffsetDateTime,
    ) {
        if (target == null) return
        val requested = requireNotNull(command.targetPageCount)
        val existing = target.expectedPayloadCount
        if (existing != null) {
            if (existing != requested) conflict("BID_RESULT targetPageCount가 최초 접수 값과 다릅니다.")
            return
        }
        if (command.pageNo != 1) conflict("BID_RESULT direct page 1이 expectedPayloadCount를 먼저 확정해야 합니다.")
        if (!ingestionPort.establishExpectedPageCount(target.id, requested, acceptedAt)) {
            consistencyError("BID_RESULT target expectedPayloadCount를 확정할 수 없습니다.")
        }
    }

    private fun existing(
        job: NaraSourcePayloadJobInsertResult,
        command: BidNoticeResultSourcePayloadIngestCommand,
        target: BidNoticeResultLockedTarget?,
    ): BidNoticeResultSourcePayloadIngestResult {
        if (job.deletedAt != null) throw MateException(NaraSourcePayloadErrorCode.DELETED_REQUEST_KEY_REUSE_NOT_ALLOWED)
        val source = sourcePort.findByProcessingJobId(job.jobId) ?: consistencyError("기존 BID_RESULT Job과 연결된 원문이 없습니다.")
        if (job.payloadType != NaraSourcePayloadType.BID_RESULT ||
            job.collectionRunId != command.collectionRunId ||
            job.collectionOperation != NaraCollectionRunOperation.BID_RESULT ||
            job.queryType != null ||
            job.pageNo != command.pageNo ||
            job.businessType != null ||
            source.processingJobId != job.jobId ||
            source.requestKey != command.requestKey ||
            source.collectionRunId != command.collectionRunId ||
            source.sourceOperation != command.sourceOperation ||
            source.requestScope != command.requestScope ||
            source.businessType != command.businessType ||
            source.requestParams != command.requestParams ||
            source.pageNo != command.pageNo ||
            source.collectionTargetId != command.targetId ||
            source.targetPageCount != command.targetPageCount ||
            target?.id != command.targetId
        ) {
            consistencyError("기존 BID_RESULT Job, 원문 또는 target identity가 현재 요청과 다릅니다.")
        }
        return source.toResult(job.copy(duplicate = true))
    }

    private fun validateStored(
        job: NaraSourcePayloadJobInsertResult,
        source: BidNoticeResultSourcePayloadRecord,
        command: BidNoticeResultSourcePayloadIngestCommand,
    ) {
        if (source.processingJobId != job.jobId ||
            source.requestKey != job.requestKey ||
            source.collectionRunId != command.collectionRunId ||
            source.sourceOperation != command.sourceOperation ||
            source.requestScope != command.requestScope ||
            source.businessType != command.businessType ||
            source.pageNo != command.pageNo ||
            source.collectionTargetId != command.targetId ||
            source.itemCount != job.itemCount
        ) {
            consistencyError("신규 BID_RESULT Job과 원문 저장 결과가 일치하지 않습니다.")
        }
    }

    private fun BidNoticeResultSourcePayloadIngestCommand.toJobInsertCommand(
        itemCount: Int,
        savedAt: OffsetDateTime,
    ) = NaraSourcePayloadJobInsertCommand(
        payloadType = NaraSourcePayloadType.BID_RESULT,
        requestKey = requestKey,
        collectionRunId = collectionRunId,
        collectionOperation = NaraCollectionRunOperation.BID_RESULT,
        queryType = null,
        pageNo = pageNo,
        itemCount = itemCount,
        savedAt = savedAt,
        businessType = null,
    )

    private fun BidNoticeResultSourcePayloadIngestCommand.toSourceInsertCommand(
        jobId: Long,
        itemCount: Int,
        savedAt: OffsetDateTime,
    ) = BidNoticeResultSourcePayloadInsertCommand(
        jobId,
        requestKey,
        sourceOperation,
        requestScope,
        businessType,
        requestParams,
        payloadJson,
        fetchedAt,
        collectionRunId,
        pageNo,
        targetId,
        targetPageCount,
        itemCount,
        savedAt,
    )

    private fun BidNoticeResultSourcePayloadIngestCommand.logicalPageQuery() =
        BidNoticeResultLogicalPageQuery(collectionRunId, sourceOperation, businessType, requestScope, pageNo, targetId)

    private fun BidNoticeResultSourcePayloadRecord.toResult(job: NaraSourcePayloadJobInsertResult) =
        BidNoticeResultSourcePayloadIngestResult(
            id,
            job.jobId,
            job.requestKey,
            job.status.toIngestStatus(),
            job.itemCount,
            job.succeededItemCount,
            job.failedItemCount,
            job.excludedItemCount,
            job.duplicate,
        )

    private fun NaraSourcePayloadJobStatus.toIngestStatus() =
        when (this) {
            NaraSourcePayloadJobStatus.PROCESSING,
            NaraSourcePayloadJobStatus.RETRY_WAIT,
            -> NaraSourcePayloadJobStatus.RECEIVED
            else -> this
        }

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun conflict(message: String): Nothing = throw MateException(GlobalErrorCode.RESOURCE_CONFLICT, message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val PENDING = "PENDING"
    }
}
