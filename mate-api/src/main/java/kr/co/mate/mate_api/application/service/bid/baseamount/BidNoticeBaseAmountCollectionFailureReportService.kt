package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionFailureReportCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionFailureReportResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionFailureReportUseCase
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditFailureReason
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRecoveryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunOutcomeTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionFailCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.service.adminaudit.AdminAuditEventRecorder
import kr.co.mate.mate_api.application.service.adminaudit.toAdminAuditContext
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService
import kr.co.mate.mate_api.application.service.bid.collectionrun.NaraCollectionRunOperationPublicationCoordinator
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraInitialTargetObservationPolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeInitialRequestKey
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

/** 나라장터 자동·수동 단건 호출의 최종 실패를 검증하고 기술 상태와 수동 작업 종료를 원자적으로 조립한다. */
@Service
class BidNoticeBaseAmountCollectionFailureReportService(
    private val recoveryPort: BidNoticeBaseAmountCollectionRecoveryPort,
    private val manualCollectionPort: BidNoticeBaseAmountManualCollectionPort,
    private val runTargetPort: BidNoticeBaseAmountCollectionRunTargetPort,
    private val operationAcceptancePort: NaraCollectionRunOperationAcceptancePort,
    private val operationPublicationCoordinator: NaraCollectionRunOperationPublicationCoordinator,
    private val technicalFailureService: BidNoticeBaseAmountTechnicalFailureService,
    private val businessTypePolicy: BidNoticeBaseAmountBusinessTypePolicy,
    private val auditRecorder: AdminAuditEventRecorder,
    private val clock: Clock,
    private val fence: NaraRangeWriteFenceService,
) : BidNoticeBaseAmountCollectionFailureReportUseCase {
    @Transactional
    override fun report(command: BidNoticeBaseAmountCollectionFailureReportCommand): BidNoticeBaseAmountCollectionFailureReportResult {
        businessTypePolicy.validateAllowed(command.targetType, command.businessType)
        val context = fence.beginForRun(command.collectionRunId, command.rangeOwnership, NaraCollectionRunOperation.BASE_AMOUNT)
        val result =
            if (command.manualCollectionRequestId == null && command.manualProcessingToken == null) {
                reportAutomatic(command)
            } else {
                reportManual(command)
            }
        fence.verifyBeforeFinish(context)
        return result
    }

    private fun reportAutomatic(
        command: BidNoticeBaseAmountCollectionFailureReportCommand,
    ): BidNoticeBaseAmountCollectionFailureReportResult {
        validateAutomaticRequest(command)
        val operationStatus =
            operationAcceptancePort.lockForPayloadIngestion(
                command.collectionRunId,
                NaraCollectionRunOperation.BASE_AMOUNT,
            )
        val target =
            runTargetPort.findTargetForUpdate(command.requestKey)
                ?: conflict("자동 재확인 Run snapshot에 등록되지 않은 requestKey입니다. requestKey=${command.requestKey}")
        validateAutomaticTarget(target, command)
        if (target.sourcePayloadId != null) {
            conflict("성공 원문이 연결된 자동 재확인 대상에는 외부 호출 실패를 연결할 수 없습니다.")
        }
        if (target.externalFailureEventId != null) {
            val result = recordTechnicalFailure(command)
            if (result.failureEventId != target.externalFailureEventId) {
                consistencyError("자동 재확인 snapshot과 기존 외부 실패 event 연결이 일치하지 않습니다.")
            }
            return result.toReportResult()
        }
        if (operationStatus != NaraCollectionRunOperationStatus.PENDING) {
            invalidInput("완료된 수집 작업에는 새로운 자동 재확인 외부 호출 실패를 접수할 수 없습니다.")
        }
        if (!recoveryPort.existsAutomaticFailureContext(command.collectionRunId, command.bidNoticeId)) {
            invalidInput("기초금액 자동 수집 실패에 대응하는 활성 공고와 Collection Run 작업을 찾을 수 없습니다.")
        }
        val result = recordTechnicalFailure(command)
        if (!runTargetPort.linkExternalFailureEvent(command.requestKey, result.failureEventId, OffsetDateTime.now(clock))) {
            consistencyError("자동 재확인 snapshot에 외부 호출 실패를 연결할 수 없습니다. requestKey=${command.requestKey}")
        }
        return result.toReportResult()
    }

    /** 저장 당시 확정한 자동 수집 대상과 이번 실패 보고의 공고·업무 유형·다음 확인 시각이 같은지 확인한다. */
    private fun validateAutomaticTarget(
        target: BidNoticeBaseAmountCollectionRunOutcomeTargetRecord,
        command: BidNoticeBaseAmountCollectionFailureReportCommand,
    ) {
        businessTypePolicy.requireSame(target.businessType, command.businessType, "자동 재확인 target과 외부 실패 보고")
        if (
            target.collectionRunId != command.collectionRunId ||
            target.bidNoticeId != command.bidNoticeId ||
            target.targetType != command.targetType ||
            !NaraInitialTargetObservationPolicy.matches(target.selectionOrigin, target.selectedNextCheckAt, command.nextCheckAt)
        ) {
            conflict("자동 재확인 snapshot 대상과 실패 요청의 Run, 공고, 유형 또는 nextCheckAt이 일치하지 않습니다.")
        }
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
        businessTypePolicy.requireSame(manual.businessType, command.businessType, "수동 수집 요청과 외부 실패 보고")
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
            val completedAt = manual.completedAt ?: consistencyError("실패한 수동 요청 완료시각이 없습니다.")
            auditRecorder.recordTerminal(
                manual.toAdminAuditContext(),
                AdminAuditResult.FAILED,
                AdminAuditFailureReason.EXTERNAL_CALL_FAILED,
                completedAt,
            )
            val result = recordTechnicalFailure(command)
            // 같은 실패 보고가 다시 오면 최초 저장 시각의 실패 기록을 다시 확인해 누락된 공개 여부 판단만 보완한다.
            operationPublicationCoordinator.failAndProject(
                NaraCollectionRunOperationFailureSaveCommand(
                    collectionRunId = manual.collectionRunId,
                    operation = NaraCollectionRunOperation.BASE_AMOUNT,
                    errorCode = command.errorCode.trim(),
                    errorMessage = command.errorMessage.trim(),
                    failedAt = completedAt,
                ),
            )
            return result.toReportResult()
        }
        if (manual.status == BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED ||
            manual.status == BidNoticeBaseAmountManualCollectionStatus.NO_DATA
        ) {
            consistencyError("완료된 수동 요청에 반대 외부 실패 결과가 전달됐습니다.")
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
        // 공고별 실패 기록과 수동 요청을 모두 저장한 뒤 한 작업 단위에서 수집 실패와 공개 여부를 함께 확정한다.
        operationPublicationCoordinator.failAndProject(
            NaraCollectionRunOperationFailureSaveCommand(
                collectionRunId = command.collectionRunId,
                operation = NaraCollectionRunOperation.BASE_AMOUNT,
                errorCode = command.errorCode.trim(),
                errorMessage = command.errorMessage.trim(),
                failedAt = failedAt,
            ),
        )
        auditRecorder.recordTerminal(
            manual.toAdminAuditContext(),
            AdminAuditResult.FAILED,
            AdminAuditFailureReason.EXTERNAL_CALL_FAILED,
            failedAt,
        )
        return result.toReportResult()
    }

    private fun validateAutomaticRequest(command: BidNoticeBaseAmountCollectionFailureReportCommand) {
        if (command.rangeOwnership != null && command.nextCheckAt == null) {
            if (command.requestKey !=
                NaraRangeInitialRequestKey.baseAmount(command.collectionRunId, command.bidNoticeId, command.targetType)
            ) {
                invalidInput("초기 대상의 canonical requestKey가 일치하지 않습니다.")
            }
            return
        }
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
    ): BidNoticeBaseAmountTechnicalFailureResult =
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

    private fun BidNoticeBaseAmountTechnicalFailureResult.toReportResult() =
        BidNoticeBaseAmountCollectionFailureReportResult(
            requestKey = requestKey,
            duplicate = duplicate,
            technicalStatus = technicalStatus,
            consecutiveFailureCount = consecutiveFailureCount,
            technicalRetryAt = technicalRetryAt,
            needsReviewAt = needsReviewAt,
        )

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private fun conflict(message: String): Nothing = throw MateException(GlobalErrorCode.RESOURCE_CONFLICT, message)
}
