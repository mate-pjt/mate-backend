package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunOutcomeTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.baseamount.event.BidNoticeBaseAmountSourcePayloadReceivedPayload
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraInitialTargetObservationPolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeInitialRequestKey
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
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
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** 기초금액 공통 Job과 원문을 같은 transaction에서 멱등하게 접수한다. */
@Service
class BidNoticeBaseAmountSourcePayloadIngestionService(
    private val sourcePayloadPort: BidNoticeBaseAmountSourcePayloadPort,
    private val manualCollectionPort: BidNoticeBaseAmountManualCollectionPort,
    private val runTargetPort: BidNoticeBaseAmountCollectionRunTargetPort,
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val operationAcceptancePort: NaraCollectionRunOperationAcceptancePort,
    private val businessTypePolicy: BidNoticeBaseAmountBusinessTypePolicy,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
    private val fence: NaraRangeWriteFenceService,
) : BidNoticeBaseAmountSourcePayloadIngestionUseCase {
    @Transactional
    override fun ingest(command: BidNoticeBaseAmountSourcePayloadIngestCommand): BidNoticeBaseAmountSourcePayloadIngestResult {
        validateCommand(command)
        val context = fence.beginForRun(command.collectionRunId, command.rangeOwnership, NaraCollectionRunOperation.BASE_AMOUNT)
        val result =
            if (command.manualCollectionRequestId == null) {
                ingestAutomatic(command)
            } else {
                ingestManual(command)
            }
        fence.verifyBeforeFinish(context)
        return result
    }

    private fun ingestAutomatic(command: BidNoticeBaseAmountSourcePayloadIngestCommand): BidNoticeBaseAmountSourcePayloadIngestResult =
        if (command.requestScope == BidNoticeBaseAmountRequestScope.BID_NOTICE) {
            ingestAutomaticBidNotice(command)
        } else {
            ingestAutomaticWindow(command)
        }

    private fun ingestAutomaticWindow(
        command: BidNoticeBaseAmountSourcePayloadIngestCommand,
    ): BidNoticeBaseAmountSourcePayloadIngestResult {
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

    private fun ingestAutomaticBidNotice(
        command: BidNoticeBaseAmountSourcePayloadIngestCommand,
    ): BidNoticeBaseAmountSourcePayloadIngestResult {
        val savedAt = OffsetDateTime.now(clock)
        val operationStatus =
            operationAcceptancePort.lockForPayloadIngestion(
                command.collectionRunId,
                NaraCollectionRunOperation.BASE_AMOUNT,
            )
        val target =
            runTargetPort.findTargetForUpdate(command.requestKey)
                ?: conflict("자동 재확인 Run snapshot에 등록되지 않은 requestKey입니다. requestKey=${command.requestKey}")
        validateAutomaticTarget(target, command)
        if (target.externalFailureEventId != null) {
            conflict("나라장터 호출 실패로 확정된 자동 재확인 대상에는 성공 원문을 연결할 수 없습니다.")
        }
        if (target.sourcePayloadId != null) {
            val existing =
                processingJobPort.findByRequestKeyIncludingDeleted(command.requestKey)
                    ?: consistencyError("자동 재확인 snapshot에 연결된 원문의 처리 Job을 찾을 수 없습니다.")
            val saved =
                sourcePayloadPort.findByProcessingJobId(existing.jobId)
                    ?: consistencyError("자동 재확인 snapshot에 연결된 원문을 찾을 수 없습니다. jobId=${existing.jobId}")
            if (saved.id != target.sourcePayloadId) {
                consistencyError("자동 재확인 snapshot과 기존 원문 연결이 일치하지 않습니다.")
            }
            return existingResult(existing, command)
        }
        if (operationStatus != NaraCollectionRunOperationStatus.PENDING) {
            invalidInput(
                "완료된 수집 작업에는 새로운 기초금액 원문 JSON을 접수할 수 없습니다. " +
                    "collectionRunId=${command.collectionRunId}, operationStatus=$operationStatus",
            )
        }

        if (processingJobPort.findByRequestKeyIncludingDeleted(command.requestKey) != null) {
            consistencyError("결과가 없는 자동 재확인 snapshot에 기존 원문 처리 Job이 존재합니다.")
        }

        val job = processingJobPort.insertIfAbsent(command.toJobInsertCommand(savedAt))
        if (job.duplicate) consistencyError("잠근 자동 재확인 snapshot에 예상하지 못한 기존 Job이 생성됐습니다.")
        val saved = sourcePayloadPort.insert(command.toInsertCommand(job.jobId, savedAt))
        validateConsistency(job, saved, command)
        if (!runTargetPort.linkSourcePayload(command.requestKey, saved.id, savedAt)) {
            consistencyError("자동 재확인 snapshot에 원문을 연결할 수 없습니다. requestKey=${command.requestKey}")
        }
        eventPublisher.publishEvent(MateEvent.create(BidNoticeBaseAmountSourcePayloadReceivedPayload(job.jobId), clock))
        return saved.toIngestResult(job)
    }

    /** 잠근 자동 target과 원문 요청의 업무 유형 및 immutable 식별자를 대조한다. */
    private fun validateAutomaticTarget(
        target: BidNoticeBaseAmountCollectionRunOutcomeTargetRecord,
        command: BidNoticeBaseAmountSourcePayloadIngestCommand,
    ) {
        businessTypePolicy.requireSame(target.businessType, command.businessType, "자동 재확인 target과 원문 접수")
        if (
            target.collectionRunId != command.collectionRunId ||
            target.bidNoticeId != command.targetBidNoticeId ||
            target.targetType != command.sourceOperation.toTargetType() ||
            !NaraInitialTargetObservationPolicy.matches(target.selectionOrigin, target.selectedNextCheckAt, command.nextCheckAt)
        ) {
            conflict("자동 재확인 snapshot 대상과 원문 요청의 Run, 공고, 유형 또는 nextCheckAt이 일치하지 않습니다.")
        }
    }

    private fun ingestManual(command: BidNoticeBaseAmountSourcePayloadIngestCommand): BidNoticeBaseAmountSourcePayloadIngestResult {
        val requestId = command.manualCollectionRequestId ?: consistencyError("수동 요청 ID가 없습니다.")
        val processingToken = command.manualProcessingToken ?: consistencyError("수동 요청 처리 token이 없습니다.")
        manualCollectionPort.lockRequestKey(command.requestKey)
        processingJobPort.findByRequestKeyIncludingDeletedForUpdate(command.requestKey)?.let { existing ->
            val manual =
                manualCollectionPort.findByIdForUpdate(requestId)
                    ?: consistencyError("수동 수집 요청을 찾을 수 없습니다. requestId=$requestId")
            validateManualIdentity(manual, command)
            validateManualProcessingRight(manual, processingToken)
            if (manual.processingJobId != existing.jobId) {
                consistencyError("수동 수집 요청과 기존 원문 처리 Job 연결이 일치하지 않습니다.")
            }
            operationAcceptancePort.lockForPayloadIngestion(
                command.collectionRunId,
                NaraCollectionRunOperation.BASE_AMOUNT,
            )
            return existingResult(existing, command)
        }

        val manual =
            manualCollectionPort.findByIdForUpdate(requestId)
                ?: invalidInput("수동 수집 요청을 찾을 수 없습니다. requestId=$requestId")
        validateManualIdentity(manual, command)
        validateManualProcessingRight(manual, processingToken)
        if (manual.processingJobId != null) {
            consistencyError("기존 Job을 찾을 수 없지만 수동 수집 요청에는 처리 Job이 연결돼 있습니다.")
        }
        val operationStatus =
            operationAcceptancePort.lockForPayloadIngestion(
                command.collectionRunId,
                NaraCollectionRunOperation.BASE_AMOUNT,
            )
        if (operationStatus != NaraCollectionRunOperationStatus.PENDING) {
            invalidInput(
                "완료된 수동 수집 작업에는 새로운 기초금액 원문 JSON을 접수할 수 없습니다. " +
                    "collectionRunId=${command.collectionRunId}, operationStatus=$operationStatus",
            )
        }

        val savedAt = OffsetDateTime.now(clock)
        val job = processingJobPort.insertIfAbsent(command.toJobInsertCommand(savedAt))
        if (job.duplicate) consistencyError("잠근 수동 requestKey에 예상하지 못한 기존 Job이 생성됐습니다.")
        val saved = sourcePayloadPort.insert(command.toInsertCommand(job.jobId, savedAt))
        validateConsistency(job, saved, command)
        check(
            manualCollectionPort.linkProcessingJob(
                requestId = requestId,
                processingToken = processingToken,
                processingJobId = job.jobId,
                updatedAt = savedAt,
            ),
        ) {
            "수동 수집 요청에 원문 처리 Job을 연결할 수 없습니다. requestId=$requestId, jobId=${job.jobId}"
        }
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

    /** requestKey 중복을 포함해 Job, 원문과 논리 요청의 업무 유형까지 동일한지 확인한다. */
    private fun validateConsistency(
        job: NaraSourcePayloadJobInsertResult,
        saved: BidNoticeBaseAmountSourcePayloadResult,
        command: BidNoticeBaseAmountSourcePayloadIngestCommand,
    ) {
        val jobBusinessType = job.businessType ?: consistencyError("기초금액 Job 업무 유형이 없습니다.")
        businessTypePolicy.requireSame(jobBusinessType, command.businessType, "기초금액 Job과 원문 접수")
        businessTypePolicy.requireSame(saved.businessType, command.businessType, "저장 원문과 원문 접수")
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
            saved.manualCollectionRequestId != command.manualCollectionRequestId ||
            !saved.requestParams.sameJsonValue(command.requestParams) ||
            saved.itemCount != job.itemCount
        ) {
            consistencyError("기초금액 Job과 원문 연결이 일치하지 않습니다. jobId=${job.jobId}, sourcePayloadId=${saved.id}")
        }
    }

    /** source operation과 업무 유형의 허용 조합 및 요청 범위별 필수값을 검증한다. */
    private fun validateCommand(command: BidNoticeBaseAmountSourcePayloadIngestCommand) {
        businessTypePolicy.validateAllowed(command.sourceOperation.toTargetType(), command.businessType)
        if ((command.manualCollectionRequestId == null) != (command.manualProcessingToken == null)) {
            invalidInput("manualCollectionRequestId와 manualProcessingToken은 함께 전달해야 합니다.")
        }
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
                    command.requestedBidNtceOrd != null ||
                    command.nextCheckAt != null ||
                    command.manualCollectionRequestId != null
                ) {
                    invalidInput("WINDOW 범위에는 target 공고 식별값, nextCheckAt과 수동 요청 정보를 전달할 수 없습니다.")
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
                val targetType = command.sourceOperation.toTargetType()
                val canonicalRequestKey =
                    if (command.rangeOwnership != null && command.manualCollectionRequestId == null && command.nextCheckAt == null) {
                        NaraRangeInitialRequestKey.baseAmount(command.collectionRunId, command.targetBidNoticeId, targetType)
                    } else if (command.manualCollectionRequestId == null) {
                        val nextCheckAt =
                            command.nextCheckAt
                                ?: invalidInput("자동 BID_NOTICE 범위에는 nextCheckAt이 필수입니다.")
                        BidNoticeBaseAmountAutomaticRequestKey.create(
                            collectionRunId = command.collectionRunId,
                            targetType = targetType,
                            bidNoticeId = command.targetBidNoticeId,
                            nextCheckAt = nextCheckAt,
                        )
                    } else {
                        if (command.nextCheckAt != null) invalidInput("수동 BID_NOTICE 범위에는 nextCheckAt을 전달할 수 없습니다.")
                        BidNoticeBaseAmountManualRequestKey.requestKey(
                            collectionRunId = command.collectionRunId,
                            targetType = targetType,
                            bidNoticeId = command.targetBidNoticeId,
                        )
                    }
                if (command.requestKey != canonicalRequestKey) {
                    invalidInput("단건 재확인 requestKey가 Run, 대상 공고와 대상 유형에 일치하지 않습니다.")
                }
            }
        }
    }

    /** 잠근 수동 요청과 원문 접수의 업무 유형 및 canonical 식별자를 대조한다. */
    private fun validateManualIdentity(
        manual: BidNoticeBaseAmountManualCollectionRecord,
        command: BidNoticeBaseAmountSourcePayloadIngestCommand,
    ) {
        businessTypePolicy.requireSame(manual.businessType, command.businessType, "수동 수집 요청과 원문 접수")
        if (
            manual.collectionRunId != command.collectionRunId ||
            manual.bidNoticeId != command.targetBidNoticeId ||
            manual.targetType != command.sourceOperation.toTargetType() ||
            manual.requestKey != command.requestKey
        ) {
            consistencyError("수동 수집 요청과 원문 접수의 Run, 공고, 대상 유형 또는 requestKey가 일치하지 않습니다.")
        }
    }

    private fun validateManualProcessingRight(
        manual: BidNoticeBaseAmountManualCollectionRecord,
        processingToken: UUID,
    ) {
        if (
            manual.status != BidNoticeBaseAmountManualCollectionStatus.PROCESSING ||
            manual.processingToken != processingToken
        ) {
            conflict("현재 처리권과 일치하는 PROCESSING 수동 요청만 원문을 접수할 수 있습니다.")
        }
    }

    private fun BidNoticeBaseAmountSourceOperation.toTargetType(): BidNoticeBaseAmountCollectionTargetType =
        when (this) {
            BidNoticeBaseAmountSourceOperation.BASE_AMOUNT -> BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT
            BidNoticeBaseAmountSourceOperation.A_VALUE -> BidNoticeBaseAmountCollectionTargetType.A_VALUE
        }

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun conflict(message: String): Nothing = throw MateException(GlobalErrorCode.RESOURCE_CONFLICT, message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

/**
 * 저장된 요청 파라미터와 새 요청을 숫자 표기와 무관하게 같은 값인지 비교한다.
 * JSONB에서 돌려받은 100(정수)과 요청의 1E2·100.0(소수)처럼 같은 수가 서로 다른 노드 타입으로 읽혀도 같다고 본다.
 */
private fun JsonNode.sameJsonValue(other: JsonNode): Boolean = equals(NUMERIC_VALUE_COMPARATOR, other)

private val NUMERIC_VALUE_COMPARATOR =
    Comparator<JsonNode> { left, right ->
        if (left.isNumber && right.isNumber) {
            left.decimalValue().compareTo(right.decimalValue())
        } else if (left == right) {
            0
        } else {
            1
        }
    }
