package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.queryType
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemDirectPageCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService
import kr.co.mate.mate_api.application.service.bid.purchaseitem.event.BidNoticePurchaseItemSourcePayloadReceivedPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraSourcePayloadErrorCode
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.OffsetDateTime

/** 구매품목 원문 한 페이지와 공통 Processing Job을 같은 transaction에서 멱등 접수한다. */
@Service
class BidNoticePurchaseItemSourcePayloadIngestionService(
    private val operationPort: NaraCollectionRunOperationAcceptancePort,
    private val collectionPort: BidNoticePurchaseItemCollectionPort,
    private val manualPort: BidNoticePurchaseItemManualCollectionPort,
    private val sourcePort: BidNoticePurchaseItemSourcePayloadPort,
    private val jobPort: NaraSourcePayloadProcessingJobPort,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
    private val fence: NaraRangeWriteFenceService,
) : BidNoticePurchaseItemSourcePayloadIngestionUseCase {
    @Transactional
    override fun ingest(command: BidNoticePurchaseItemSourcePayloadIngestCommand): BidNoticePurchaseItemSourcePayloadIngestResult {
        val context = fence.beginForRun(command.collectionRunId, command.rangeOwnership, NaraCollectionRunOperation.PURCHASE_ITEM)
        val result = ingestCurrent(command)
        fence.verifyBeforeFinish(context)
        return result
    }

    private fun ingestCurrent(command: BidNoticePurchaseItemSourcePayloadIngestCommand): BidNoticePurchaseItemSourcePayloadIngestResult {
        val metadata = validate(command)
        validateManualProcessingRight(command, metadata)
        val status = operationPort.lockForPayloadIngestion(command.collectionRunId, NaraCollectionRunOperation.PURCHASE_ITEM)
        if (status != NaraCollectionRunOperationStatus.RUNNING) invalidInput("RUNNING PURCHASE_ITEM operation에만 원문을 접수할 수 있습니다.")
        val acceptedAt = OffsetDateTime.now(clock)
        if (metadata.queryType == NaraBidNoticeQueryType.BID_NOTICE_NO) {
            collectionPort.acceptDirectPage(
                PurchaseItemDirectPageCommand(
                    command.collectionRunId,
                    requireNotNull(command.collectionTargetId),
                    command.operation.businessType,
                    command.requestKey,
                    metadata.pageNo,
                    requireNotNull(command.targetPageCount),
                    acceptedAt,
                ),
            )
        }
        jobPort.findByRequestKeyIncludingDeleted(command.requestKey)?.let { return existing(it, command, metadata) }
        val itemCount = calculateItemCount(command.payloadJson)
        val job =
            jobPort.insertIfAbsent(
                NaraSourcePayloadJobInsertCommand(
                    NaraSourcePayloadType.PURCHASE_ITEM,
                    command.requestKey,
                    command.collectionRunId,
                    NaraCollectionRunOperation.PURCHASE_ITEM,
                    metadata.queryType,
                    metadata.pageNo,
                    itemCount,
                    acceptedAt,
                    command.operation.businessType,
                ),
            )
        if (job.duplicate) return existing(job, command, metadata)
        val source =
            sourcePort.insert(
                PurchaseItemSourcePayloadInsertCommand(
                    job.jobId,
                    command.requestKey,
                    command.source,
                    command.operation.apiOperation,
                    command.collectionMode.name,
                    command.requestParams,
                    command.payloadJson,
                    command.fetchedAt,
                    command.collectionRunId,
                    command.operation.businessType,
                    metadata.queryType,
                    metadata.pageNo,
                    command.collectionTargetId,
                    command.targetPageCount,
                    itemCount,
                    acceptedAt,
                    command.manualCollectionRequestId,
                ),
            )
        eventPublisher.publishEvent(MateEvent.create(BidNoticePurchaseItemSourcePayloadReceivedPayload(job.jobId), clock))
        return BidNoticePurchaseItemSourcePayloadIngestResult(source.id, job.jobId, job.requestKey, job.status, false)
    }

    private fun existing(
        job: NaraSourcePayloadJobInsertResult,
        command: BidNoticePurchaseItemSourcePayloadIngestCommand,
        metadata: Metadata,
    ): BidNoticePurchaseItemSourcePayloadIngestResult {
        if (job.deletedAt != null) throw MateException(NaraSourcePayloadErrorCode.DELETED_REQUEST_KEY_REUSE_NOT_ALLOWED)
        val source = sourcePort.findByProcessingJobId(job.jobId) ?: consistencyError("기존 Job과 연결된 구매품목 원문이 없습니다.")
        if (job.payloadType != NaraSourcePayloadType.PURCHASE_ITEM ||
            job.collectionRunId != command.collectionRunId ||
            job.collectionOperation != NaraCollectionRunOperation.PURCHASE_ITEM ||
            job.businessType != command.operation.businessType ||
            job.queryType != metadata.queryType ||
            job.pageNo != metadata.pageNo ||
            source.requestKey != job.requestKey ||
            source.source != command.source ||
            source.collectionMode != command.collectionMode.name ||
            source.requestParams != command.requestParams ||
            source.sourceOperation != command.operation.apiOperation ||
            source.collectionTargetId != command.collectionTargetId ||
            source.targetPageCount != command.targetPageCount ||
            source.manualCollectionRequestId != command.manualCollectionRequestId ||
            source.itemCount != job.itemCount
        ) {
            consistencyError("기존 구매품목 논리 요청이 현재 요청과 일치하지 않습니다.")
        }
        return BidNoticePurchaseItemSourcePayloadIngestResult(source.id, job.jobId, job.requestKey, job.status, true)
    }

    private fun validate(command: BidNoticePurchaseItemSourcePayloadIngestCommand): Metadata {
        if ((command.manualCollectionRequestId == null) != (command.manualProcessingToken == null)) {
            invalidInput("manualCollectionRequestId와 manualProcessingToken은 함께 전달해야 합니다.")
        }
        if ((command.manualCollectionRequestId == null) == (command.collectionMode == NaraCollectionMode.MANUAL_REPAIR)) {
            invalidInput("수동 요청만 MANUAL_REPAIR collectionMode를 사용할 수 있습니다.")
        }
        if (command.source != "NARA" ||
            command.collectionRunId <= 0 ||
            command.collectionOperation != NaraCollectionRunOperation.PURCHASE_ITEM ||
            command.requestKey.isBlank()
        ) {
            invalidInput("구매품목 원문 접수 기본 값이 올바르지 않습니다.")
        }
        val queryType =
            try {
                command.queryType()
            } catch (exception: IllegalArgumentException) {
                invalidInput(
                    exception.message ?: "조회 유형이 올바르지 않습니다.",
                )
            }
        val pageNo = positiveInt(command.requestParams.path("pageNo").asText()) ?: invalidInput("requestParams.pageNo는 양수여야 합니다.")
        when (queryType) {
            NaraBidNoticeQueryType.REGISTERED_AT ->
                if (command.collectionTargetId != null ||
                    command.targetPageCount != null
                ) {
                    invalidInput("Window 원문에는 target 정보를 보낼 수 없습니다.")
                }
            NaraBidNoticeQueryType.BID_NOTICE_NO ->
                if (command.collectionTargetId == null ||
                    command.targetPageCount == null ||
                    command.targetPageCount <= 0 ||
                    pageNo > command.targetPageCount
                ) {
                    invalidInput("단건 원문의 targetId, 양의 targetPageCount와 page 범위가 올바르지 않습니다.")
                }
            else -> invalidInput("구매품목은 등록일시와 공고번호 조회만 지원합니다.")
        }
        return Metadata(queryType, pageNo)
    }

    /** 새 원문 명령만 현재 manual token으로 fence한다. 접수된 Job finalizer는 공통 Job token만 사용한다. */
    private fun validateManualProcessingRight(
        command: BidNoticePurchaseItemSourcePayloadIngestCommand,
        metadata: Metadata,
    ) {
        val requestId = command.manualCollectionRequestId ?: return
        val token = command.manualProcessingToken ?: invalidInput("manualProcessingToken이 필요합니다.")
        if (metadata.queryType != NaraBidNoticeQueryType.BID_NOTICE_NO) invalidInput("수동 구매품목 원문은 단건 조회만 허용합니다.")
        val manual = manualPort.findByIdForUpdate(requestId) ?: invalidInput("구매품목 수동 요청을 찾을 수 없습니다.")
        if (manual.status != BidNoticePurchaseItemManualCollectionStatus.PROCESSING || manual.processingToken != token) {
            conflict("현재 구매품목 수동 요청 처리권과 일치하지 않는 token입니다.")
        }
        if (manual.collectionRunId != command.collectionRunId ||
            manual.collectionTargetId != command.collectionTargetId ||
            manual.businessType != command.operation.businessType ||
            command.requestKey != BidNoticePurchaseItemRequestKey.page(manual.directRequestKey, metadata.pageNo)
        ) {
            conflict("수동 요청과 원문 Run, target, 업무 유형 또는 page requestKey가 일치하지 않습니다.")
        }
    }

    private fun calculateItemCount(payload: JsonNode): Int {
        val items = payload.path("response").path("body").path("items")
        val item = items.path("item")
        return when {
            item.isArray -> item.size()
            item.isObject -> 1
            items.isArray -> items.size()
            else -> 0
        }
    }

    private fun positiveInt(value: String): Int? = value.takeIf { it.matches(Regex("[1-9][0-9]{0,8}")) }?.toInt()

    private data class Metadata(
        val queryType: NaraBidNoticeQueryType,
        val pageNo: Int,
    )

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private fun conflict(message: String): Nothing = throw MateException(GlobalErrorCode.RESOURCE_CONFLICT, message)
}
