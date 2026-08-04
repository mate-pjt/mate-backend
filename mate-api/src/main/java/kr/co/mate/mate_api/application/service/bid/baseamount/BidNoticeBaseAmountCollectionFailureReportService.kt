package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionFailureReportCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionFailureReportResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionFailureReportUseCase
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRecoveryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionFailCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** Airflow 자동 단건 호출의 최종 실패를 검증하고 기술 상태와 함께 원자적으로 저장한다. */
@Service
class BidNoticeBaseAmountCollectionFailureReportService(
    private val recoveryPort: BidNoticeBaseAmountCollectionRecoveryPort,
    private val manualCollectionPort: BidNoticeBaseAmountManualCollectionPort,
    private val operationAcceptancePort: NaraCollectionRunOperationAcceptancePort,
    private val collectionRunPort: NaraCollectionRunPort,
    private val technicalFailureService: BidNoticeBaseAmountTechnicalFailureService,
    private val clock: Clock,
) : BidNoticeBaseAmountCollectionFailureReportUseCase {
    @Transactional
    override fun report(command: BidNoticeBaseAmountCollectionFailureReportCommand): BidNoticeBaseAmountCollectionFailureReportResult =
        if (command.manualCollectionRequestId == null && command.manualProcessingToken == null) {
            reportAutomatic(command)
        } else {
            reportManual(command)
        }

    private fun reportAutomatic(
        command: BidNoticeBaseAmountCollectionFailureReportCommand,
    ): BidNoticeBaseAmountCollectionFailureReportResult {
        validateAutomaticRequest(command)
        if (!recoveryPort.existsAutomaticFailureContext(command.collectionRunId, command.bidNoticeId)) {
            invalidInput("기초금액 자동 수집 실패에 대응하는 활성 공고와 Collection Run 작업을 찾을 수 없습니다.")
        }
        return recordTechnicalFailure(command)
    }

    private fun reportManual(
        command: BidNoticeBaseAmountCollectionFailureReportCommand,
    ): BidNoticeBaseAmountCollectionFailureReportResult {
        val requestId = command.manualCollectionRequestId ?: invalidInput("manualCollectionRequestId가 필요합니다.")
        val processingToken = command.manualProcessingToken ?: invalidInput("manualProcessingToken이 필요합니다.")
        if (command.nextCheckAt != null) invalidInput("수동 수집 실패에는 nextCheckAt을 전달할 수 없습니다.")
        val canonical =
            BidNoticeBaseAmountManualRequestKey.requestKey(
                collectionRunId = command.collectionRunId,
                targetType = command.targetType,
                bidNoticeId = command.bidNoticeId,
            )
        if (command.requestKey != canonical) invalidInput("수동 수집 실패 requestKey가 Run, 공고와 대상 유형에 일치하지 않습니다.")

        val manual =
            manualCollectionPort.findByIdForUpdate(requestId)
                ?: invalidInput("수동 수집 요청을 찾을 수 없습니다. requestId=$requestId")
        if (
            manual.collectionRunId != command.collectionRunId ||
            manual.bidNoticeId != command.bidNoticeId ||
            manual.targetType != command.targetType ||
            manual.requestKey != command.requestKey
        ) {
            consistencyError("수동 수집 실패 요청과 저장된 수동 요청의 식별 정보가 일치하지 않습니다.")
        }
        if (manual.processingToken != processingToken) {
            invalidInput("현재 수동 수집 처리권과 일치하지 않는 token입니다.")
        }
        if (manual.status == BidNoticeBaseAmountManualCollectionStatus.FAILED) {
            return recordTechnicalFailure(command)
        }
        if (manual.status != BidNoticeBaseAmountManualCollectionStatus.PROCESSING || manual.processingJobId != null) {
            invalidInput("나라장터 호출 단계의 PROCESSING 수동 요청만 이 실패 API로 확정할 수 있습니다.")
        }
        val operationStatus =
            operationAcceptancePort.lockForPayloadIngestion(
                command.collectionRunId,
                NaraCollectionRunOperation.BASE_AMOUNT,
            )
        if (operationStatus != NaraCollectionRunOperationStatus.PENDING) {
            consistencyError("수동 수집 실패 확정 전에 Collection Run operation이 이미 종료됐습니다.")
        }
        val failedAt = OffsetDateTime.now(clock)
        val result = recordTechnicalFailure(command)
        check(
            manualCollectionPort.fail(
                BidNoticeBaseAmountManualCollectionFailCommand(
                    requestId = requestId,
                    processingJobId = null,
                    errorCode = command.errorCode.trim(),
                    errorMessage = command.errorMessage.trim(),
                    completedAt = failedAt,
                ),
            ),
        ) {
            "수동 수집 요청을 실패 상태로 저장할 수 없습니다. requestId=$requestId"
        }
        collectionRunPort.failOperation(
            NaraCollectionRunOperationFailureSaveCommand(
                collectionRunId = command.collectionRunId,
                operation = NaraCollectionRunOperation.BASE_AMOUNT,
                errorCode = command.errorCode.trim(),
                errorMessage = command.errorMessage.trim(),
                failedAt = failedAt,
            ),
        )
        return result
    }

    private fun validateAutomaticRequest(command: BidNoticeBaseAmountCollectionFailureReportCommand) {
        val nextCheckAt = command.nextCheckAt ?: invalidInput("자동 단건 재확인 실패에는 nextCheckAt이 필요합니다.")
        val canonicalRequestKey =
            BidNoticeBaseAmountAutomaticRequestKey.create(
                collectionRunId = command.collectionRunId,
                targetType = command.targetType,
                bidNoticeId = command.bidNoticeId,
                nextCheckAt = nextCheckAt,
            )
        if (command.requestKey != canonicalRequestKey) {
            invalidInput("자동 단건 재확인 실패 requestKey가 Run, 대상 공고, 대상 유형과 nextCheckAt에 일치하지 않습니다.")
        }
    }

    private fun recordTechnicalFailure(
        command: BidNoticeBaseAmountCollectionFailureReportCommand,
    ): BidNoticeBaseAmountCollectionFailureReportResult {
        val result =
            technicalFailureService.recordFailure(
                BidNoticeBaseAmountTechnicalFailureCommand(
                    requestKey = command.requestKey,
                    collectionRunId = command.collectionRunId,
                    bidNoticeId = command.bidNoticeId,
                    targetType = command.targetType,
                    failureSource = BidNoticeBaseAmountCollectionFailureSource.NARA_CALL,
                    processingJobId = null,
                    errorCode = command.errorCode.trim(),
                    errorMessage = command.errorMessage.trim(),
                ),
            )
        return BidNoticeBaseAmountCollectionFailureReportResult(
            requestKey = result.requestKey,
            duplicate = result.duplicate,
            technicalStatus = result.technicalStatus,
            consecutiveFailureCount = result.consecutiveFailureCount,
            technicalRetryAt = result.technicalRetryAt,
            needsReviewAt = result.needsReviewAt,
        )
    }

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
