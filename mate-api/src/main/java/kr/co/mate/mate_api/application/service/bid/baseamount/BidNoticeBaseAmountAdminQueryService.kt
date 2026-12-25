package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionFailureHistoryItem
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminDetailResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminItem
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminPageQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminPageResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetResumeCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetResumeResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetResumeUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminDetailResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminItem
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminPageQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminPageResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionJobAuditItem
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionPayloadAuditItem
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRecoveryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminQueryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminQueryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateResumeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionFailureHistoryReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetAdminReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionAdminReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.domain.bid.service.BidNoticeBaseAmountRecheckPolicy
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

@Service
class BidNoticeBaseAmountAdminQueryService(
    private val targetQueryPort: BidNoticeBaseAmountCollectionTargetAdminQueryPort,
    private val manualQueryPort: BidNoticeBaseAmountManualCollectionAdminQueryPort,
) : BidNoticeBaseAmountCollectionTargetAdminQueryUseCase,
    BidNoticeBaseAmountManualCollectionAdminQueryUseCase {
    @Transactional(readOnly = true)
    override fun findTargets(query: BidNoticeBaseAmountCollectionTargetAdminPageQuery): BidNoticeBaseAmountCollectionTargetAdminPageResult {
        val page = targetQueryPort.findPage(query)
        return BidNoticeBaseAmountCollectionTargetAdminPageResult(
            items = page.items.map { it.toItem() },
            page = query.page,
            size = query.size,
            totalElements = page.totalElements,
        )
    }

    @Transactional(readOnly = true)
    override fun findTarget(
        query: BidNoticeBaseAmountCollectionTargetAdminDetailQuery,
    ): BidNoticeBaseAmountCollectionTargetAdminDetailResult {
        requirePositiveId(query.bidNoticeId, "공고 ID")
        val target =
            targetQueryPort.findTarget(query.bidNoticeId, query.targetType)
                ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "기초금액 운영 조치 대상을 찾을 수 없습니다.")
        return BidNoticeBaseAmountCollectionTargetAdminDetailResult(
            target = target.toItem(),
            recentFailures =
                targetQueryPort
                    .findRecentFailures(query.bidNoticeId, query.targetType, RECENT_FAILURE_LIMIT)
                    .map { it.toItem() },
        )
    }

    @Transactional(readOnly = true)
    override fun findRequests(
        query: BidNoticeBaseAmountManualCollectionAdminPageQuery,
    ): BidNoticeBaseAmountManualCollectionAdminPageResult {
        val page = manualQueryPort.findPage(query)
        return BidNoticeBaseAmountManualCollectionAdminPageResult(
            items = page.items.map { it.toItem() },
            page = query.page,
            size = query.size,
            totalElements = page.totalElements,
        )
    }

    @Transactional(readOnly = true)
    override fun findRequest(requestId: Long): BidNoticeBaseAmountManualCollectionAdminDetailResult {
        requirePositiveId(requestId, "수동 요청 ID")
        val detail =
            manualQueryPort.findDetail(requestId)
                ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "수동 수집 요청을 찾을 수 없습니다.")
        return BidNoticeBaseAmountManualCollectionAdminDetailResult(
            request = detail.request.toItem(),
            idempotencyKey = detail.request.idempotencyKey,
            requestKey = detail.request.requestKey,
            job =
                detail.job?.let {
                    BidNoticeBaseAmountManualCollectionJobAuditItem(
                        jobId = it.jobId,
                        requestKey = it.requestKey,
                        collectionRunId = it.collectionRunId,
                        status = it.status,
                        itemCount = it.itemCount,
                        succeededItemCount = it.succeededItemCount,
                        failedItemCount = it.failedItemCount,
                        excludedItemCount = it.excludedItemCount,
                        deletedAt = it.deletedAt,
                    )
                },
            sourcePayload =
                detail.sourcePayload?.let {
                    BidNoticeBaseAmountManualCollectionPayloadAuditItem(
                        sourcePayloadId = it.sourcePayloadId,
                        requestKey = it.requestKey,
                        collectionRunId = it.collectionRunId,
                        processingJobId = it.processingJobId,
                        manualCollectionRequestId = it.manualCollectionRequestId,
                        deletedAt = it.deletedAt,
                    )
                },
        )
    }

    private fun BidNoticeBaseAmountCollectionTargetAdminReadModel.toItem() =
        BidNoticeBaseAmountCollectionTargetAdminItem(
            bidNoticeId = bidNoticeId,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            bidNtceNm = bidNtceNm,
            targetType = targetType,
            businessStatus = businessStatus,
            technicalStatus = technicalStatus,
            consecutiveFailureCount = consecutiveFailureCount,
            technicalRetryAt = technicalRetryAt,
            lastFailureAt = lastFailureAt,
            lastFailureCode = lastFailureCode,
            lastFailureMessage = lastFailureMessage,
            needsReviewAt = needsReviewAt,
            lastResumedAt = lastResumedAt,
        )

    private fun BidNoticeBaseAmountCollectionFailureHistoryReadModel.toItem() =
        BidNoticeBaseAmountCollectionFailureHistoryItem(
            failureEventId = failureEventId,
            requestKey = requestKey,
            collectionRunId = collectionRunId,
            failureSource = failureSource,
            processingJobId = processingJobId,
            errorCode = errorCode,
            errorMessage = errorMessage,
            failedAt = failedAt,
        )

    private fun BidNoticeBaseAmountManualCollectionAdminReadModel.toItem() =
        BidNoticeBaseAmountManualCollectionAdminItem(
            requestId = requestId,
            manualExecutionId = manualExecutionId,
            bidNoticeId = bidNoticeId,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            bidNtceNm = bidNtceNm,
            targetType = targetType,
            status = status,
            collectionRunId = collectionRunId,
            processingJobId = processingJobId,
            processingStartedAt = processingStartedAt,
            completedAt = completedAt,
            lastErrorCode = lastErrorCode,
            lastErrorMessage = lastErrorMessage,
            requestedByPrincipal = requestedByPrincipal,
            requestedByOperatorId = requestedByOperatorId,
            createdAt = createdAt,
        )

    private companion object {
        const val RECENT_FAILURE_LIMIT = 20
    }

    private fun requirePositiveId(
        id: Long,
        label: String,
    ) {
        if (id <= 0) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "${label}는 양수여야 합니다.")
    }
}

@Service
class BidNoticeBaseAmountCollectionTargetRecoveryService(
    private val recoveryPort: BidNoticeBaseAmountCollectionRecoveryPort,
    private val clock: Clock,
) : BidNoticeBaseAmountCollectionTargetResumeUseCase {
    @Transactional
    override fun resume(command: BidNoticeBaseAmountCollectionTargetResumeCommand): BidNoticeBaseAmountCollectionTargetResumeResult {
        if (command.bidNoticeId <= 0) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "공고 ID는 양수여야 합니다.")
        }
        val target =
            recoveryPort.findResumeTargetForUpdate(command.bidNoticeId, command.targetType)
                ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "기초금액 운영 조치 대상을 찾을 수 없습니다.")
        if (
            target.technicalStatus != BidNoticeBaseAmountTechnicalStatus.NEEDS_REVIEW ||
            target.consecutiveFailureCount < 4
        ) {
            throw MateException(GlobalErrorCode.RESOURCE_CONFLICT, "NEEDS_REVIEW 상태만 재개할 수 있습니다.")
        }
        val currentAt = OffsetDateTime.now(clock)
        val recheckBaseDate =
            target.recheckBaseDate
                ?: throw MateException(GlobalErrorCode.RESOURCE_CONFLICT, "입찰마감일과 개찰일이 모두 없어 자동 재확인을 재개할 수 없습니다.")
        if (BidNoticeBaseAmountRecheckPolicy.isExpired(currentAt, recheckBaseDate)) {
            throw MateException(GlobalErrorCode.RESOURCE_CONFLICT, "입찰마감 후 재확인 가능 기간이 지났습니다.")
        }
        recoveryPort.resumeTechnicalState(
            BidNoticeBaseAmountTechnicalStateResumeCommand(
                bidNoticeId = command.bidNoticeId,
                targetType = command.targetType,
                resumedAt = currentAt,
            ),
        )
        return BidNoticeBaseAmountCollectionTargetResumeResult(
            bidNoticeId = command.bidNoticeId,
            targetType = command.targetType,
            technicalStatus = BidNoticeBaseAmountTechnicalStatus.ACTIVE,
            consecutiveFailureCount = 0,
            technicalRetryAt = null,
            needsReviewAt = null,
            lastResumedAt = currentAt,
        )
    }
}
