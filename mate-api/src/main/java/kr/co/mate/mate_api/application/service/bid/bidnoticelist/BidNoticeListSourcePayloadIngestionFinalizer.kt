package kr.co.mate.mate_api.application.service.bid.bidnoticelist

import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeListSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.result.BidNoticeListSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePagePort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.event.BidNoticeListSourcePayloadReceivedPayload
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeLockedWriteContext
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService
import kr.co.mate.mate_api.application.service.nara.countNaraResponseItems
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePageMetadata
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import kr.co.mate.mate_api.global.exception.NaraSourcePayloadErrorCode
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Airflow가 전달한 나라장터 원본 응답을 멱등하게 저장한다.
 *
 * 실행 잠금과 원문·Job 저장을 한 transaction에 묶고, 재전송은 논리 요청과 준비된 증거를 확인한 뒤 기존 접수 결과를 재사용한다.
 */
@Service
class BidNoticeListSourcePayloadIngestionFinalizer(
    private val repository: BidNoticeListSourcePayloadPort,
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val operationAcceptancePort: NaraCollectionRunOperationAcceptancePort,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
    private val coveragePagePort: NaraCollectionCoveragePagePort,
    private val coveragePort: NaraCollectionCoveragePort,
    private val fence: NaraRangeWriteFenceService,
) {
    /**
     * 미리 해석한 metadata와 수락 원문·Job을 같은 transaction에 저장한다.
     * @param command 수락할 목록 원문 요청이다.
     * @param metadata 쓰기 transaction 밖에서 준비한 증거이며 standalone·legacy 요청은 null이다.
     * @return 현재 저장 권한을 통과한 같은 원문 재전송이면 기존 접수 결과를 반환한다.
     * @throws MateException opt-in 페이지 충돌, bound 요청 범위·owner 거절 또는 잘못된 실제 TX는 전체 rollback한다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun ingestPrepared(
        command: BidNoticeListSourcePayloadIngestCommand,
        metadata: NaraCollectionCoveragePageMetadata?,
    ): BidNoticeListSourcePayloadIngestResult {
        validateCollectionRunContext(command)
        // REQUIRED를 유지해 outer RC의 원자성을 보존하며 실제 JDBC 모드는 fence가 직접 확인한다.
        val context = fence.beginForRun(command.collectionRunId, command.rangeOwnership)
        validateBoundRequest(context, command, metadata)
        val result = writePrepared(command, metadata)
        // 기존 접수·경합 중복·신규 어느 반환도 마지막 검산을 빠져나가지 못한다.
        fence.verifyBeforeFinish(context)
        return result
    }

    /** 모든 반환은 바깥의 동일 TX 마지막 검산을 거친다. 원문 파싱은 이 함수에서 반복하지 않는다. */
    private fun writePrepared(
        command: BidNoticeListSourcePayloadIngestCommand,
        metadata: NaraCollectionCoveragePageMetadata?,
    ): BidNoticeListSourcePayloadIngestResult {
        val queryType = command.queryType()

        val itemCount = command.payloadJson.countNaraResponseItems()
        val operationStatus = lockCollectionOperation(command)
        val savedAt = OffsetDateTime.now(clock)
        if (metadata == null && command.collectionRunId?.let(coveragePort::findPlan) != null) {
            throw MateException(NaraCollectionCoverageErrorCode.INVALID_EVIDENCE)
        }
        // 기존 완료와 같은 잠금 순서에서 재전송 충돌을 먼저 확인한다.
        if (command.collectionRunId != null && metadata != null) {
            coveragePagePort.validatePageIdentity(command.collectionRunId, command.requestKey, metadata)
        }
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

        // 새로운 접수일 때만 처리 Job과 원문을 함께 만들며 경합 재전송은 기존 결과로 되돌린다.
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

        // 수락한 원문에 준비된 증거를 고정한 뒤 커밋 이후 정규화할 이벤트를 발행한다.
        if (command.collectionRunId != null && metadata != null) {
            coveragePagePort.saveAcceptedPage(command.collectionRunId, saved.id, job.jobId, metadata)
        }
        publishSourcePayloadReceived(job.jobId)

        return saved.toIngestResult(job)
    }

    /** bound owner는 고정된 업무·기간·크기의 요청만 접수한다. 응답 오류 자체는 접수 거절로 바꾸지 않는다. */
    private fun validateBoundRequest(
        context: NaraRangeLockedWriteContext,
        command: BidNoticeListSourcePayloadIngestCommand,
        metadata: NaraCollectionCoveragePageMetadata?,
    ) {
        val plan = context.binding?.targetIdentity?.coveragePlan ?: return
        if (metadata == null ||
            metadata.group !in plan.expectedGroups ||
            metadata.group.sourceOperation != command.operation ||
            metadata.windowStart != plan.windowStart ||
            metadata.windowEndExclusive != plan.windowEndExclusive ||
            metadata.requestPageSize != plan.pageSize ||
            metadata.requestPage !in 1..10_000
        ) {
            invalidBoundRequest()
        }
        val request = command.requestParams
        // 정해진 다섯 요청 scalar만 비교한다. 오류 envelope·행 배열·fingerprint를 잠금 안에서 재파싱하지 않는다.
        if (requestScalar(request.path("pageNo")) != metadata.requestPage.toString() ||
            requestScalar(request.path("numOfRows")) != plan.pageSize.toString() ||
            requestScalar(request.path("inqryBgnDt")) != SOURCE_MINUTE.format(plan.windowStart) ||
            requestScalar(request.path("inqryEndDt")) != SOURCE_MINUTE.format(plan.windowEndExclusive.minusSeconds(60)) ||
            requestScalar(request.path("inqryDiv")) != metadata.group.queryType.inqryDiv
        ) {
            invalidBoundRequest()
        }
    }

    /** 기존 원천 metadata 파서와 같은 문자열·정수 표현만 사용하며 소수·boolean을 추정 변환하지 않는다. */
    private fun requestScalar(value: JsonNode): String? =
        when {
            value.isString -> value.stringValue()
            value.isIntegralNumber -> value.toString()
            else -> null
        }

    private fun invalidBoundRequest(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)

    /** 실행에 소속된 원문은 완료와 같은 순서로 잠그며 standalone 요청은 null을 반환한다. */
    private fun lockCollectionOperation(command: BidNoticeListSourcePayloadIngestCommand): NaraCollectionRunOperationStatus? =
        command.collectionRunId?.let { collectionRunId ->
            operationAcceptancePort.lockForPayloadIngestion(
                collectionRunId = collectionRunId,
                operation = NaraCollectionRunOperation.BID_NOTICE_LIST,
            )
        }

    /** 기존 원문·Job의 논리 요청을 검산한 뒤 결과를 재사용하며 삭제된 키는 다시 수락하지 않는다. */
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
            if (command.collectionRunId?.let(coveragePort::findPlan) !=
                null
            ) {
                throw MateException(NaraCollectionCoverageErrorCode.PAGE_CONFLICT)
            }
            consistencyError("기존 공고 목록 원문 처리 Job이 요청과 일치하지 않습니다. jobId=${job.jobId}")
        }

        val saved =
            repository.findByProcessingJobId(job.jobId)
                ?: consistencyError("기존 공고 목록 원문 처리 Job과 연결된 원문 JSON을 찾을 수 없습니다. jobId=${job.jobId}")
        validateExistingLogicalRequest(saved, command)
        validateConsistency(job.copy(duplicate = true), saved, command)
        return saved.toIngestResult(job.copy(duplicate = true))
    }

    /** 원문과 Job이 같은 항목 수·업무·신규 여부로 원자적으로 저장되었는지 확인한다. */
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

    /** 재전송의 실행·source·조건 변경을 거절하며 opt-in 충돌은 공개된 409로 전달한다. */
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
            if (command.collectionRunId?.let(coveragePort::findPlan) !=
                null
            ) {
                throw MateException(NaraCollectionCoverageErrorCode.PAGE_CONFLICT)
            }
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
        if (command.rangeOwnership != null && command.collectionRunId == null) {
            throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        }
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

    private companion object {
        private val SOURCE_MINUTE = DateTimeFormatter.ofPattern("yyyyMMddHHmm").withZone(ZoneId.of("Asia/Seoul"))
    }
}
