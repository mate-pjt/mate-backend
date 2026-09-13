package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionClaimResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionClaimUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCompleteUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCreateResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionFailureOrigin
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionFailureUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionTerminalResult
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditFailureReason
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.ManualCollectionAvailabilityPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemManualCollectionFailCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemManualCollectionInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.result.PurchaseItemAppliedResult
import kr.co.mate.mate_api.application.service.adminaudit.AdminAuditEventRecorder
import kr.co.mate.mate_api.application.service.adminaudit.toAdminAuditContext
import kr.co.mate.mate_api.application.service.bid.collectionrun.NaraCollectionRunOperationPublicationCoordinator
import kr.co.mate.mate_api.application.service.bid.purchaseitem.event.BidNoticePurchaseItemManualCollectionRequestedPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemApplyResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** 구매품목 수동 수집 요청을 만들고, 한 작업자에게 맡긴 요청의 완료·실패 결과를 안전하게 반영한다. */
@Service
class BidNoticePurchaseItemManualCollectionService(
    private val manualPort: BidNoticePurchaseItemManualCollectionPort,
    private val collectionPort: BidNoticePurchaseItemCollectionPort,
    private val runPort: NaraCollectionRunPort,
    private val operationPublicationCoordinator: NaraCollectionRunOperationPublicationCoordinator,
    private val auditRecorder: AdminAuditEventRecorder,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
    private val availability: ManualCollectionAvailabilityPort,
) : BidNoticePurchaseItemManualCollectionCreateUseCase,
    BidNoticePurchaseItemManualCollectionClaimUseCase,
    BidNoticePurchaseItemManualCollectionCompleteUseCase,
    BidNoticePurchaseItemManualCollectionFailureUseCase {
    private val errorCodePattern = Regex("[A-Z][A-Z0-9_.-]{0,99}")

    @Transactional
    override fun create(command: BidNoticePurchaseItemManualCollectionCreateCommand): BidNoticePurchaseItemManualCollectionCreateResult {
        // 테스트에서 전체 수집을 눌러도 run·target·job·이벤트가 남지 않도록 첫 단계에서 확인한다.
        availability.requireAvailable()
        validateCreate(command)
        val key = command.idempotencyKey.trim()
        manualPort.lockIdempotencyKey(key)
        manualPort.findByIdempotencyKey(key)?.let {
            if (it.bidNoticeId != command.bidNoticeId) conflict("같은 idempotencyKey가 다른 공고에 사용됐습니다.")
            auditRecorder.recordAccepted(it.toAdminAuditContext(), it.createdAt)
            return it.toCreateResult(duplicate = true)
        }
        val notice = manualPort.lockNotice(command.bidNoticeId) ?: invalidInput("존재하지 않거나 삭제된 공고입니다.")
        if (notice.businessType != BidType.GOODS) {
            invalidInput("물품 공고만 구매품목을 수동 수집할 수 있습니다.")
        }
        manualPort.findActive(command.bidNoticeId)?.let {
            auditRecorder.recordAccepted(it.toAdminAuditContext(), it.createdAt)
            return it.toCreateResult(duplicate = true)
        }

        val createdAt = OffsetDateTime.now(clock)
        val executionId = UUID.randomUUID()
        val run =
            runPort.saveIfAbsent(
                NaraCollectionRunSaveCommand(
                    collectionRunKey = "NARA:PURCHASE_ITEM:MANUAL:$executionId",
                    collectionMode = NaraCollectionMode.MANUAL_REPAIR,
                    windowStart = createdAt,
                    windowEnd = createdAt,
                    operations = listOf(NaraCollectionRunOperation.PURCHASE_ITEM),
                    startedAt = createdAt,
                ),
            )
        if (run.duplicate) consistencyError("새 수동 실행 UUID로 기존 Run이 조회됐습니다.")
        val target = collectionPort.createManualTarget(run.collectionRunId, command.bidNoticeId, createdAt)
        val saved =
            manualPort.insert(
                PurchaseItemManualCollectionInsertCommand(
                    executionId,
                    key,
                    command.bidNoticeId,
                    notice.businessType,
                    run.collectionRunId,
                    target.id,
                    command.requestedByPrincipal.trim(),
                    command.requestedByOperatorId,
                    createdAt,
                ),
            )
        auditRecorder.recordAccepted(saved.toAdminAuditContext(), createdAt)
        eventPublisher.publishEvent(MateEvent.create(BidNoticePurchaseItemManualCollectionRequestedPayload(saved.requestId), clock))
        return saved.toCreateResult(duplicate = false)
    }

    @Transactional
    override fun claim(
        requestId: Long,
        triggerGeneration: Long,
    ): BidNoticePurchaseItemManualCollectionClaimResult {
        if (requestId <= 0 || triggerGeneration <= 0) invalidInput("requestId와 triggerGeneration은 양수여야 합니다.")
        val claimed =
            manualPort.claim(requestId, triggerGeneration, UUID.randomUUID(), OffsetDateTime.now(clock))
                ?: return BidNoticePurchaseItemManualCollectionClaimResult(
                    requestId,
                    false,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    triggerGeneration,
                )
        return BidNoticePurchaseItemManualCollectionClaimResult(
            claimed.requestId,
            true,
            claimed.collectionRunId,
            NaraCollectionMode.MANUAL_REPAIR,
            NaraCollectionRunOperation.PURCHASE_ITEM,
            claimed.collectionTargetId,
            claimed.bidNoticeId,
            claimed.bidNtceNo,
            claimed.bidNtceOrd,
            claimed.businessType,
            claimed.businessType.toSourceOperation(),
            claimed.directRequestKey,
            claimed.processingToken,
            claimed.triggerGeneration,
        )
    }

    @Transactional
    override fun complete(
        command: BidNoticePurchaseItemManualCollectionCompleteCommand,
    ): BidNoticePurchaseItemManualCollectionTerminalResult {
        val manual = lockCurrent(command.requestId, command.manualProcessingToken)
        if (manual.status.isTerminal()) {
            if (manual.status == BidNoticePurchaseItemManualCollectionStatus.FAILED) {
                consistencyError("실패한 구매품목 수동 요청에 반대 완료 결과가 전달됐습니다.")
            }
            val completedAt = recordExistingTerminal(manual)
            // 같은 완료 요청이 다시 오면 최초 완료 시각의 작업과 공고별 기록을 다시 읽어 누락된 공개 여부만 보완한다.
            operationPublicationCoordinator.completeAndProject(
                NaraCollectionRunOperationCompleteSaveCommand(
                    manual.collectionRunId,
                    NaraCollectionRunOperation.PURCHASE_ITEM,
                    completedAt,
                ),
            )
            return manual.terminalResult(duplicate = true)
        }
        val completedAt = OffsetDateTime.now(clock)
        // 이미 저장된 공고별 수집 대상, 결과 확인, 원문 처리 기록을 검증해 작업 종료와 사용자 공개 여부를 함께 반영한다.
        val operation =
            operationPublicationCoordinator.completeAndProject(
                NaraCollectionRunOperationCompleteSaveCommand(
                    manual.collectionRunId,
                    NaraCollectionRunOperation.PURCHASE_ITEM,
                    completedAt,
                ),
            )
        val applied = collectionPort.findAppliedResult(manual.collectionTargetId)
        val manualStatus = completionStatus(applied, operation.operationStatus)
        if (manualStatus == BidNoticePurchaseItemManualCollectionStatus.FAILED) {
            check(
                manualPort.fail(
                    PurchaseItemManualCollectionFailCommand(
                        manual.requestId,
                        command.manualProcessingToken,
                        command.terminalErrorCode ?: applied.externalErrorCode ?: "PURCHASE_ITEM_MANUAL_COLLECTION_FAILED",
                        command.terminalErrorMessage
                            ?: applied.externalErrorMessage
                            ?: "구매품목 수동 수집 결과를 현재 목록에 반영할 수 없습니다.",
                        completedAt,
                    ),
                ),
            ) { "구매품목 수동 요청을 실패 상태로 저장할 수 없습니다. requestId=${manual.requestId}" }
            auditRecorder.recordTerminal(
                manual.toAdminAuditContext(),
                AdminAuditResult.FAILED,
                AdminAuditFailureReason.COLLECTION_RESULT_FAILED,
                completedAt,
            )
        } else {
            check(
                manualPort.complete(
                    PurchaseItemManualCollectionCompleteCommand(
                        manual.requestId,
                        command.manualProcessingToken,
                        manualStatus,
                        completedAt,
                    ),
                ),
            ) { "구매품목 수동 요청을 완료할 수 없습니다. requestId=${manual.requestId}" }
            auditRecorder.recordTerminal(manual.toAdminAuditContext(), AdminAuditResult.COMPLETED, null, completedAt)
        }
        return BidNoticePurchaseItemManualCollectionTerminalResult(
            manual.requestId,
            manualStatus,
            manual.collectionRunId,
            NaraCollectionRunOperation.PURCHASE_ITEM,
            operation.operationStatus,
            operation.duplicate,
        )
    }

    @Transactional
    override fun fail(command: BidNoticePurchaseItemManualCollectionFailureCommand): BidNoticePurchaseItemManualCollectionTerminalResult {
        validateFailure(command)
        val manual = lockCurrent(command.requestId, command.manualProcessingToken)
        if (manual.status.isTerminal()) {
            if (manual.status != BidNoticePurchaseItemManualCollectionStatus.FAILED) {
                consistencyError("완료된 구매품목 수동 요청에 반대 실패 결과가 전달됐습니다.")
            }
            val completedAt = recordExistingTerminal(manual)
            val errorCode = manual.lastErrorCode ?: consistencyError("실패한 구매품목 수동 요청 오류 코드가 없습니다.")
            val errorMessage = manual.lastErrorMessage ?: consistencyError("실패한 구매품목 수동 요청 오류 메시지가 없습니다.")
            // 최초 실패 정보와 시각으로 같은 실패 요청인지 확인한 뒤 공고별 실패 기록을 공개 여부 판단에 다시 반영한다.
            operationPublicationCoordinator.failAndProject(
                NaraCollectionRunOperationFailureSaveCommand(
                    manual.collectionRunId,
                    NaraCollectionRunOperation.PURCHASE_ITEM,
                    errorCode,
                    errorMessage,
                    completedAt,
                ),
            )
            return manual.terminalResult(duplicate = true)
        }
        val failedAt = OffsetDateTime.now(clock)
        // 공고별 실패 기록이 실제로 남은 경우에만 해당 수집을 시도 완료로 보고 사용자 공개 여부 판단에 반영한다.
        val operation =
            operationPublicationCoordinator.failAndProject(
                NaraCollectionRunOperationFailureSaveCommand(
                    manual.collectionRunId,
                    NaraCollectionRunOperation.PURCHASE_ITEM,
                    command.errorCode.trim(),
                    command.errorMessage.trim(),
                    failedAt,
                ),
            )
        check(
            manualPort.fail(
                PurchaseItemManualCollectionFailCommand(
                    manual.requestId,
                    command.manualProcessingToken,
                    command.errorCode.trim(),
                    command.errorMessage.trim(),
                    failedAt,
                ),
            ),
        ) { "구매품목 수동 요청을 실패 상태로 저장할 수 없습니다. requestId=${manual.requestId}" }
        auditRecorder.recordTerminal(
            manual.toAdminAuditContext(),
            AdminAuditResult.FAILED,
            command.auditOrigin.toAuditFailureReason(),
            failedAt,
        )
        return BidNoticePurchaseItemManualCollectionTerminalResult(
            manual.requestId,
            BidNoticePurchaseItemManualCollectionStatus.FAILED,
            manual.collectionRunId,
            NaraCollectionRunOperation.PURCHASE_ITEM,
            operation.operationStatus,
            operation.duplicate,
        )
    }

    private fun completionStatus(
        applied: PurchaseItemAppliedResult,
        operationStatus: NaraCollectionRunOperationStatus,
    ): BidNoticePurchaseItemManualCollectionStatus {
        if (operationStatus != NaraCollectionRunOperationStatus.COMPLETED) {
            return BidNoticePurchaseItemManualCollectionStatus.FAILED
        }
        return when {
            applied.applyResult == BidNoticePurchaseItemApplyResult.SUPERSEDED ->
                BidNoticePurchaseItemManualCollectionStatus.SUCCEEDED
            applied.applyResult == BidNoticePurchaseItemApplyResult.APPLIED &&
                applied.sectionStatus == BidNoticeEnrichmentStatus.NO_ROWS ->
                BidNoticePurchaseItemManualCollectionStatus.NO_DATA
            applied.applyResult == BidNoticePurchaseItemApplyResult.APPLIED &&
                applied.sectionStatus == BidNoticeEnrichmentStatus.HAS_ROWS ->
                BidNoticePurchaseItemManualCollectionStatus.SUCCEEDED
            else -> BidNoticePurchaseItemManualCollectionStatus.FAILED
        }
    }

    private fun lockCurrent(
        requestId: Long,
        token: UUID,
    ): PurchaseItemManualCollectionRecord {
        if (requestId <= 0) invalidInput("requestId는 양수여야 합니다.")
        val manual = manualPort.findByIdForUpdate(requestId) ?: invalidInput("구매품목 수동 요청을 찾을 수 없습니다.")
        if (manual.processingToken != token) conflict("현재 구매품목 수동 요청 처리권과 일치하지 않는 token입니다.")
        if (manual.status != BidNoticePurchaseItemManualCollectionStatus.PROCESSING && !manual.status.isTerminal()) {
            conflict("PROCESSING 수동 요청만 terminal callback을 처리할 수 있습니다.")
        }
        return manual
    }

    private fun validateCreate(command: BidNoticePurchaseItemManualCollectionCreateCommand) {
        if (command.idempotencyKey.isBlank() ||
            command.idempotencyKey.trim().length > 250
        ) {
            invalidInput("idempotencyKey는 1자 이상 250자 이하여야 합니다.")
        }
        if (command.bidNoticeId <= 0) invalidInput("bidNoticeId는 양수여야 합니다.")
        if (command.requestedByPrincipal.isBlank() ||
            command.requestedByPrincipal.trim().length > 100
        ) {
            invalidInput("요청자 principal이 올바르지 않습니다.")
        }
        if (command.requestedByOperatorId != null && command.requestedByOperatorId <= 0) {
            invalidInput("requestedByOperatorId는 양수여야 합니다.")
        }
    }

    private fun validateFailure(command: BidNoticePurchaseItemManualCollectionFailureCommand) {
        if (!errorCodePattern.matches(command.errorCode.trim())) invalidInput("errorCode 형식이 올바르지 않습니다.")
        if (command.errorMessage.isBlank() || command.errorMessage.trim().length > 1000) invalidInput("errorMessage는 1자 이상 1000자 이하여야 합니다.")
    }

    private fun PurchaseItemManualCollectionRecord.toCreateResult(duplicate: Boolean) =
        BidNoticePurchaseItemManualCollectionCreateResult(
            requestId,
            manualExecutionId,
            status,
            collectionRunId,
            collectionTargetId,
            duplicate,
        )

    private fun PurchaseItemManualCollectionRecord.terminalResult(duplicate: Boolean) =
        BidNoticePurchaseItemManualCollectionTerminalResult(
            requestId,
            status,
            collectionRunId,
            NaraCollectionRunOperation.PURCHASE_ITEM,
            if (status == BidNoticePurchaseItemManualCollectionStatus.FAILED) {
                NaraCollectionRunOperationStatus.FAILED
            } else {
                NaraCollectionRunOperationStatus.COMPLETED
            },
            duplicate,
        )

    /** 같은 완료 요청이 다시 오면 최초 완료 시각으로 감사 기록을 보완하고 그 시각을 공개 여부 판단 단계에 전달한다. */
    private fun recordExistingTerminal(manual: PurchaseItemManualCollectionRecord): OffsetDateTime {
        val completedAt = manual.completedAt ?: consistencyError("terminal 수동 요청 완료시각이 없습니다.")
        if (manual.status == BidNoticePurchaseItemManualCollectionStatus.FAILED) {
            auditRecorder.recordTerminal(
                manual.toAdminAuditContext(),
                AdminAuditResult.FAILED,
                AdminAuditFailureReason.COLLECTION_RESULT_FAILED,
                completedAt,
            )
        } else {
            auditRecorder.recordTerminal(manual.toAdminAuditContext(), AdminAuditResult.COMPLETED, null, completedAt)
        }
        return completedAt
    }

    private fun BidNoticePurchaseItemManualCollectionFailureOrigin.toAuditFailureReason() =
        when (this) {
            BidNoticePurchaseItemManualCollectionFailureOrigin.CALLBACK -> AdminAuditFailureReason.CALLBACK_REPORTED_FAILURE
            BidNoticePurchaseItemManualCollectionFailureOrigin.SOURCE_JOB_RECOVERY ->
                AdminAuditFailureReason.STALE_SOURCE_JOB_FAILED
        }

    private fun BidNoticePurchaseItemManualCollectionStatus.isTerminal() =
        this in
            setOf(
                BidNoticePurchaseItemManualCollectionStatus.SUCCEEDED,
                BidNoticePurchaseItemManualCollectionStatus.NO_DATA,
                BidNoticePurchaseItemManualCollectionStatus.FAILED,
            )

    private fun BidType.toSourceOperation() =
        when (this) {
            BidType.GOODS -> BidNoticePurchaseItemSourceOperation.GOODS
            BidType.SERVICE -> BidNoticePurchaseItemSourceOperation.SERVICE
            else -> consistencyError("지원하지 않는 구매품목 수동 업무 유형입니다. businessType=$this")
        }

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun conflict(message: String): Nothing = throw MateException(GlobalErrorCode.RESOURCE_CONFLICT, message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
