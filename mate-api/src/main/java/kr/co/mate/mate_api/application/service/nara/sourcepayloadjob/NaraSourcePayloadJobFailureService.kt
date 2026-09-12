package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkRetryWaitCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/**
 * 처리 결과 transaction이 rollback된 뒤 Job 재시도 또는 최종 실패 상태를 별도 transaction으로 기록한다.
 */
@Service
class NaraSourcePayloadJobFailureService(
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val policyRegistry: NaraSourcePayloadJobPolicyRegistry,
    private val terminalFailureHandlerRegistry: NaraSourcePayloadJobTerminalFailureHandlerRegistry,
    private val clock: Clock,
    private val writeGuard: NaraSourcePayloadJobWriteGuard,
) {
    /**
     * 실제 현재 job을 잠근 뒤 영구/소진은 FAILED, 나머지는 RETRY_WAIT로 저장한다.
     * @param claim 원래 worker의 token과 서버 owner이며 실제 row를 대신하지 않는다.
     * @param exception 유효 worker가 처리 중 만난 기술적 오류다. fence 거절 자체는 전달하면 안 된다.
     * @param permanent 같은 자료를 다시 처리해도 회복할 수 없는 오류이면 true다.
     * @return job 또는 token 부재는 false이며 true만 실제 상태 저장을 뜻한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 권한·연결 거절은 실패 기록도 전체 rollback한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun recordFailure(
        claim: NaraSourcePayloadJobClaimResult,
        exception: RuntimeException,
        permanent: Boolean,
    ): Boolean {
        val guard = writeGuard.beginOwned(claim) ?: return false
        val actual = processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken) ?: return false
        val lockedClaim = writeGuard.verifyLockedClaim(guard, actual, claim.processingToken)
        val policy = policyRegistry.get(lockedClaim.payloadType)
        val failedAt = OffsetDateTime.now(clock)
        val errorMessage = normalizeErrorMessage(exception.message)

        val changed =
            if (permanent || lockedClaim.processingAttemptCount >= policy.maxProcessingAttempts) {
                terminalFailureHandlerRegistry.handleIfPresent(
                    NaraSourcePayloadJobTerminalFailureContext(
                        jobId = lockedClaim.jobId,
                        payloadType = lockedClaim.payloadType,
                        requestKey = lockedClaim.requestKey,
                        collectionRunId = lockedClaim.collectionRunId,
                        collectionOperation = lockedClaim.collectionOperation,
                        errorCode =
                            if (permanent) {
                                PERMANENT_FAILURE_CODE
                            } else {
                                RETRY_EXHAUSTED_CODE
                            },
                        errorMessage = errorMessage,
                        failedAt = failedAt,
                    ),
                )
                check(
                    processingJobPort.markFailed(
                        NaraSourcePayloadJobMarkFailedCommand(
                            jobId = lockedClaim.jobId,
                            processingToken = lockedClaim.processingToken,
                            errorMessage = errorMessage,
                            failedAt = failedAt,
                        ),
                    ),
                ) {
                    "잠근 나라장터 원문 처리 Job을 최종 실패로 저장할 수 없습니다. jobId=${lockedClaim.jobId}"
                }
                true
            } else {
                processingJobPort.markRetryWait(
                    NaraSourcePayloadJobMarkRetryWaitCommand(
                        jobId = lockedClaim.jobId,
                        processingToken = lockedClaim.processingToken,
                        errorMessage = errorMessage,
                        nextRetryAt = failedAt.plus(policy.retryDelay),
                        updatedAt = failedAt,
                    ),
                )
            }
        writeGuard.finish(guard)
        return changed
    }

    private fun normalizeErrorMessage(message: String?): String =
        message
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.take(MAX_ERROR_MESSAGE_LENGTH)
            ?: DEFAULT_ERROR_MESSAGE

    private companion object {
        private const val DEFAULT_ERROR_MESSAGE = "나라장터 원문 JSON 처리 중 예상하지 못한 오류가 발생했습니다."
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
        private const val PERMANENT_FAILURE_CODE = "PERMANENT_PROCESSING_FAILURE"
        private const val RETRY_EXHAUSTED_CODE = "PROCESSING_RETRY_EXHAUSTED"
    }
}
