package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionClaimCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionClaimResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionClaimUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionCreateResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionPendingItem
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionPendingQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionPendingResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionPendingUseCase
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.ManualCollectionAvailabilityPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.service.adminaudit.AdminAuditEventRecorder
import kr.co.mate.mate_api.application.service.adminaudit.toAdminAuditContext
import kr.co.mate.mate_api.application.service.bid.baseamount.event.BidNoticeBaseAmountManualCollectionRequestedPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** 수동 수집 요청 생성, 안전망 조회와 처리권 획득을 조립한다. */
@Service
class BidNoticeBaseAmountManualCollectionService(
    private val manualCollectionPort: BidNoticeBaseAmountManualCollectionPort,
    private val collectionRunPort: NaraCollectionRunPort,
    private val businessTypePolicy: BidNoticeBaseAmountBusinessTypePolicy,
    private val auditRecorder: AdminAuditEventRecorder,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
    private val availability: ManualCollectionAvailabilityPort,
) : BidNoticeBaseAmountManualCollectionCreateUseCase,
    BidNoticeBaseAmountManualCollectionPendingUseCase,
    BidNoticeBaseAmountManualCollectionClaimUseCase {
    @Transactional
    override fun create(command: BidNoticeBaseAmountManualCollectionCreateCommand): BidNoticeBaseAmountManualCollectionCreateResult {
        // 외부 실행을 금지한 환경에서는 대기 작업이나 감사 기록을 만들기 전에 거절한다.
        availability.requireAvailable()
        command.validate()
        val idempotencyKey = command.idempotencyKey.trim()
        manualCollectionPort.lockIdempotencyKey(idempotencyKey)
        manualCollectionPort.findByIdempotencyKey(idempotencyKey)?.let { existing ->
            validateLogicalRequest(existing, command)
            auditRecorder.recordAccepted(existing.toAdminAuditContext(), existing.createdAt)
            return existing.toCreateResult(duplicate = true)
        }

        val notice =
            manualCollectionPort.lockActiveNotice(command.bidNoticeId)
                ?: invalidInput("존재하지 않거나 삭제된 공고에는 수동 수집을 요청할 수 없습니다.")
        businessTypePolicy.validateAllowed(command.targetType, notice.businessType)
        manualCollectionPort.findActive(command.bidNoticeId, command.targetType)?.let { active ->
            businessTypePolicy.requireSame(active.businessType, notice.businessType, "활성 수동 수집 요청과 공고")
            auditRecorder.recordAccepted(active.toAdminAuditContext(), active.createdAt)
            return active.toCreateResult(duplicate = true)
        }

        val createdAt = OffsetDateTime.now(clock)
        val manualExecutionId = UUID.randomUUID()
        val run =
            collectionRunPort.saveIfAbsent(
                NaraCollectionRunSaveCommand(
                    collectionRunKey = BidNoticeBaseAmountManualRequestKey.collectionRunKey(manualExecutionId),
                    collectionMode = NaraCollectionMode.MANUAL_REPAIR,
                    windowStart = createdAt,
                    windowEnd = createdAt,
                    operations = listOf(NaraCollectionRunOperation.BASE_AMOUNT),
                    startedAt = createdAt,
                ),
            )
        if (run.duplicate) consistencyError("새 수동 실행 UUID로 기존 Collection Run이 조회됐습니다.")
        val saved =
            manualCollectionPort.insert(
                BidNoticeBaseAmountManualCollectionInsertCommand(
                    manualExecutionId = manualExecutionId,
                    idempotencyKey = idempotencyKey,
                    bidNoticeId = command.bidNoticeId,
                    targetType = command.targetType,
                    businessType = notice.businessType,
                    collectionRunId = run.collectionRunId,
                    requestKey =
                        BidNoticeBaseAmountManualRequestKey.requestKey(
                            collectionRunId = run.collectionRunId,
                            targetType = command.targetType,
                            bidNoticeId = command.bidNoticeId,
                        ),
                    requestedByPrincipal = command.requestedByPrincipal.trim(),
                    requestedByOperatorId = command.requestedByOperatorId,
                    createdAt = createdAt,
                ),
            )
        auditRecorder.recordAccepted(saved.toAdminAuditContext(), createdAt)
        eventPublisher.publishEvent(
            MateEvent.create(BidNoticeBaseAmountManualCollectionRequestedPayload(saved.requestId), clock),
        )
        return saved.toCreateResult(duplicate = false)
    }

    override fun findPending(query: BidNoticeBaseAmountManualCollectionPendingQuery): BidNoticeBaseAmountManualCollectionPendingResult {
        if (query.limit !in 1..100) invalidInput("limit은 1 이상 100 이하여야 합니다.")
        return BidNoticeBaseAmountManualCollectionPendingResult(
            requests =
                manualCollectionPort.findPending(query.limit).map {
                    BidNoticeBaseAmountManualCollectionPendingItem(it.requestId, it.createdAt)
                },
        )
    }

    @Transactional
    override fun claim(command: BidNoticeBaseAmountManualCollectionClaimCommand): BidNoticeBaseAmountManualCollectionClaimResult {
        if (command.requestId <= 0) invalidInput("requestId는 양수여야 합니다.")
        val claimed =
            manualCollectionPort.claim(
                requestId = command.requestId,
                processingToken = UUID.randomUUID(),
                claimedAt = OffsetDateTime.now(clock),
            ) ?: return BidNoticeBaseAmountManualCollectionClaimResult(
                requestId = command.requestId,
                claimed = false,
                collectionRunId = null,
                bidNoticeId = null,
                bidNtceNo = null,
                bidNtceOrd = null,
                targetType = null,
                businessType = null,
                requestKey = null,
                processingToken = null,
            )
        return BidNoticeBaseAmountManualCollectionClaimResult(
            requestId = claimed.requestId,
            claimed = true,
            collectionRunId = claimed.collectionRunId,
            bidNoticeId = claimed.bidNoticeId,
            bidNtceNo = claimed.bidNtceNo,
            bidNtceOrd = claimed.bidNtceOrd,
            targetType = claimed.targetType,
            businessType = claimed.businessType,
            requestKey = claimed.requestKey,
            processingToken = claimed.processingToken,
        )
    }

    private fun BidNoticeBaseAmountManualCollectionCreateCommand.validate() {
        if (idempotencyKey.isBlank() || idempotencyKey.trim().length > 250) {
            invalidInput("idempotencyKey는 1자 이상 250자 이하여야 합니다.")
        }
        if (bidNoticeId <= 0) invalidInput("bidNoticeId는 양수여야 합니다.")
        if (requestedByPrincipal.isBlank() || requestedByPrincipal.trim().length > 100) {
            invalidInput("요청자 principal은 1자 이상 100자 이하여야 합니다.")
        }
        if (requestedByOperatorId != null && requestedByOperatorId <= 0) {
            invalidInput("requestedByOperatorId는 양수여야 합니다.")
        }
    }

    /** 기존 idempotency key가 같은 공고·대상과 허용된 업무 유형을 가리키는지 확인한다. */
    private fun validateLogicalRequest(
        existing: BidNoticeBaseAmountManualCollectionRecord,
        command: BidNoticeBaseAmountManualCollectionCreateCommand,
    ) {
        businessTypePolicy.validateAllowed(existing.targetType, existing.businessType)
        if (existing.bidNoticeId != command.bidNoticeId || existing.targetType != command.targetType) {
            consistencyError("같은 idempotencyKey가 다른 공고 또는 대상 유형에 사용됐습니다.")
        }
    }

    private fun BidNoticeBaseAmountManualCollectionRecord.toCreateResult(
        duplicate: Boolean,
    ): BidNoticeBaseAmountManualCollectionCreateResult =
        BidNoticeBaseAmountManualCollectionCreateResult(
            requestId = requestId,
            manualExecutionId = manualExecutionId,
            status = status,
            collectionRunId = collectionRunId,
            duplicate = duplicate,
        )

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
