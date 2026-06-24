package kr.co.mate.mate_api.application.service.bid.sourcepayload

import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadProcessResult
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.SourcePayloadProcessingPort
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadMarkRetryWaitCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.result.SourcePayloadClaimResult
import kr.co.mate.mate_api.application.service.bid.sourcepayload.parser.NaraBidNoticeBatchFailure
import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

@Service
class SourcePayloadFailureRecorder(
    private val sourcePayloadProcessingPort: SourcePayloadProcessingPort,
    private val properties: SourcePayloadProperties,
    private val clock: Clock,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun markBatchFailure(
        claim: SourcePayloadClaimResult,
        failure: NaraBidNoticeBatchFailure,
    ): SourcePayloadProcessResult {
        val failedAt = OffsetDateTime.now(clock)
        val updated =
            sourcePayloadProcessingPort.markFailed(
                SourcePayloadMarkFailedCommand(
                    sourcePayloadId = claim.id,
                    processingToken = claim.processingToken,
                    errorMessage = failure.toErrorMessage(),
                    failedAt = failedAt,
                ),
            )

        return if (updated) failedResult(claim.id) else SourcePayloadProcessResult.skipped(claim.id)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun recordSystemFailure(
        claim: SourcePayloadClaimResult,
        exception: RuntimeException,
    ): SourcePayloadProcessResult {
        val now = OffsetDateTime.now(clock)
        val errorMessage = exception.toErrorMessage()

        val status =
            if (claim.processingAttemptCount >= properties.maxProcessingAttempts) {
                val updated =
                    sourcePayloadProcessingPort.markFailed(
                        SourcePayloadMarkFailedCommand(
                            sourcePayloadId = claim.id,
                            processingToken = claim.processingToken,
                            errorMessage = errorMessage,
                            failedAt = now,
                        ),
                    )
                if (updated) SourcePayloadStatus.FAILED else null
            } else {
                val updated =
                    sourcePayloadProcessingPort.markRetryWait(
                        SourcePayloadMarkRetryWaitCommand(
                            sourcePayloadId = claim.id,
                            processingToken = claim.processingToken,
                            errorMessage = errorMessage,
                            nextRetryAt = now.plus(properties.retryDelay),
                            updatedAt = now,
                        ),
                    )
                if (updated) SourcePayloadStatus.RETRY_WAIT else null
            }

        return if (status == null) {
            SourcePayloadProcessResult.skipped(claim.id)
        } else {
            SourcePayloadProcessResult(
                sourcePayloadId = claim.id,
                processed = true,
                status = status,
                succeededItemCount = 0,
                failedItemCount = 0,
            )
        }
    }

    private fun failedResult(sourcePayloadId: Long): SourcePayloadProcessResult =
        SourcePayloadProcessResult(
            sourcePayloadId = sourcePayloadId,
            processed = true,
            status = SourcePayloadStatus.FAILED,
            succeededItemCount = 0,
            failedItemCount = 0,
        )

    private fun NaraBidNoticeBatchFailure.toErrorMessage(): String =
        truncateErrorMessage("batchFailure code=${errorCode.name}, field=${errorField ?: ""}, message=$errorMessage")

    private fun RuntimeException.toErrorMessage(): String =
        truncateErrorMessage("${javaClass.simpleName}: ${message ?: "source payload 처리 중 시스템 오류가 발생했습니다."}")

    private fun truncateErrorMessage(message: String): String = message.take(MAX_ERROR_MESSAGE_LENGTH)

    private companion object {
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
    }
}
