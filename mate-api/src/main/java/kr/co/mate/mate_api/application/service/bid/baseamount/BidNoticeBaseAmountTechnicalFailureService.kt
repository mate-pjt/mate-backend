package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRecoveryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountFailureEventInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateResetCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateUpdateCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountTechnicalStateResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime

/**
 * 자동 단건 재확인 기술 실패의 멱등 기록과 backoff 계산을 담당한다.
 *
 * 호출자가 소유한 transaction에 참여해야 하므로 이 서비스는 별도 transaction을 열지 않는다.
 */
@Service
class BidNoticeBaseAmountTechnicalFailureService(
    private val recoveryPort: BidNoticeBaseAmountCollectionRecoveryPort,
    private val clock: Clock,
) {
    fun recordFailure(command: BidNoticeBaseAmountTechnicalFailureCommand): BidNoticeBaseAmountTechnicalFailureResult {
        validate(command)
        val failedAt = OffsetDateTime.now(clock)
        val event =
            recoveryPort.insertFailureEventIfAbsent(
                BidNoticeBaseAmountFailureEventInsertCommand(
                    requestKey = command.requestKey,
                    collectionRunId = command.collectionRunId,
                    bidNoticeId = command.bidNoticeId,
                    targetType = command.targetType,
                    failureSource = command.failureSource,
                    processingJobId = command.processingJobId,
                    errorCode = command.errorCode,
                    errorMessage = command.errorMessage,
                    failedAt = failedAt,
                ),
            )
        validateDuplicateContext(command, event.collectionRunId, event.bidNoticeId, event.targetType)
        if (event.duplicate) {
            return recoveryPort
                .findTechnicalState(command.bidNoticeId, command.targetType)
                ?.toFailureResult(event.id, command.requestKey, duplicate = true)
                ?: invariantError("중복 기술 실패 이력에 대응하는 대상 상태가 없습니다.")
        }

        val current =
            recoveryPort.lockOrCreateTechnicalState(
                bidNoticeId = command.bidNoticeId,
                targetType = command.targetType,
                createdAt = failedAt,
            )
        val nextCount = current.consecutiveFailureCount + 1
        val isNeedsReview = nextCount >= NEEDS_REVIEW_THRESHOLD
        val nextStatus =
            if (isNeedsReview) {
                BidNoticeBaseAmountTechnicalStatus.NEEDS_REVIEW
            } else {
                BidNoticeBaseAmountTechnicalStatus.ACTIVE
            }
        val retryAt =
            if (isNeedsReview) {
                null
            } else {
                failedAt.plus(retryDelay(nextCount))
            }
        val needsReviewAt =
            if (isNeedsReview) {
                current.needsReviewAt ?: failedAt
            } else {
                null
            }
        recoveryPort.updateTechnicalState(
            BidNoticeBaseAmountTechnicalStateUpdateCommand(
                bidNoticeId = command.bidNoticeId,
                targetType = command.targetType,
                technicalStatus = nextStatus,
                consecutiveFailureCount = nextCount,
                technicalRetryAt = retryAt,
                lastFailureAt = failedAt,
                lastFailureCode = command.errorCode,
                lastFailureMessage = command.errorMessage,
                lastFailureRequestKey = command.requestKey,
                needsReviewAt = needsReviewAt,
                updatedAt = failedAt,
            ),
        )
        return BidNoticeBaseAmountTechnicalFailureResult(
            failureEventId = event.id,
            requestKey = command.requestKey,
            duplicate = false,
            technicalStatus = nextStatus,
            consecutiveFailureCount = nextCount,
            technicalRetryAt = retryAt,
            needsReviewAt = needsReviewAt,
        )
    }

    fun reset(
        bidNoticeId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
    ) {
        recoveryPort.resetTechnicalState(
            BidNoticeBaseAmountTechnicalStateResetCommand(
                bidNoticeId = bidNoticeId,
                targetType = targetType,
                resetAt = OffsetDateTime.now(clock),
            ),
        )
    }

    private fun validate(command: BidNoticeBaseAmountTechnicalFailureCommand) {
        if (command.requestKey.isBlank() || command.requestKey.length > MAX_REQUEST_KEY_LENGTH) {
            invalidInput("requestKey는 1자 이상 $MAX_REQUEST_KEY_LENGTH 이하여야 합니다.")
        }
        if (command.errorCode.isBlank() || command.errorCode.length > MAX_ERROR_CODE_LENGTH) {
            invalidInput("errorCode는 1자 이상 $MAX_ERROR_CODE_LENGTH 이하여야 합니다.")
        }
        if (command.errorMessage.isBlank() || command.errorMessage.length > MAX_ERROR_MESSAGE_LENGTH) {
            invalidInput("errorMessage는 1자 이상 $MAX_ERROR_MESSAGE_LENGTH 이하여야 합니다.")
        }
        when (command.failureSource) {
            BidNoticeBaseAmountCollectionFailureSource.NARA_CALL ->
                if (command.processingJobId != null) {
                    invariantError("나라장터 호출 실패에는 Job id를 지정할 수 없습니다.")
                }

            BidNoticeBaseAmountCollectionFailureSource.SOURCE_PAYLOAD_JOB ->
                if (command.processingJobId == null) {
                    invariantError("원문 처리 Job 실패에는 Job id가 필요합니다.")
                }
        }
    }

    private fun validateDuplicateContext(
        command: BidNoticeBaseAmountTechnicalFailureCommand,
        existingCollectionRunId: Long,
        existingBidNoticeId: Long,
        existingTargetType: BidNoticeBaseAmountCollectionTargetType,
    ) {
        if (
            command.collectionRunId != existingCollectionRunId ||
            command.bidNoticeId != existingBidNoticeId ||
            command.targetType != existingTargetType
        ) {
            invariantError("같은 requestKey가 다른 Run, 공고 또는 대상 유형에 사용되었습니다.")
        }
    }

    private fun BidNoticeBaseAmountTechnicalStateResult.toFailureResult(
        failureEventId: Long,
        requestKey: String,
        duplicate: Boolean,
    ): BidNoticeBaseAmountTechnicalFailureResult =
        BidNoticeBaseAmountTechnicalFailureResult(
            failureEventId = failureEventId,
            requestKey = requestKey,
            duplicate = duplicate,
            technicalStatus = technicalStatus,
            consecutiveFailureCount = consecutiveFailureCount,
            technicalRetryAt = technicalRetryAt,
            needsReviewAt = needsReviewAt,
        )

    private fun retryDelay(failureCount: Int): Duration =
        when (failureCount) {
            1 -> Duration.ofMinutes(10)
            2 -> Duration.ofMinutes(30)
            3 -> Duration.ofHours(2)
            else -> invariantError("자동 재시도 가능한 실패 횟수가 아닙니다. failureCount=$failureCount")
        }

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun invariantError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val NEEDS_REVIEW_THRESHOLD = 4
        const val MAX_REQUEST_KEY_LENGTH = 250
        const val MAX_ERROR_CODE_LENGTH = 100
        const val MAX_ERROR_MESSAGE_LENGTH = 1000
    }
}
