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
    private val clock: Clock,
) {
    /**
     * 영구 오류이거나 최대 시도를 사용한 Job은 FAILED로 끝내고, 나머지는 정책의 지연 시간만큼 재시도를 기다린다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun recordFailure(
        claim: NaraSourcePayloadJobClaimResult,
        exception: RuntimeException,
        permanent: Boolean,
    ): Boolean {
        val policy = policyRegistry.get(claim.payloadType)
        val failedAt = OffsetDateTime.now(clock)
        val errorMessage = exception.message ?: DEFAULT_ERROR_MESSAGE

        return if (permanent || claim.processingAttemptCount >= policy.maxProcessingAttempts) {
            processingJobPort.markFailed(
                NaraSourcePayloadJobMarkFailedCommand(
                    jobId = claim.jobId,
                    processingToken = claim.processingToken,
                    errorMessage = errorMessage,
                    failedAt = failedAt,
                ),
            )
        } else {
            processingJobPort.markRetryWait(
                NaraSourcePayloadJobMarkRetryWaitCommand(
                    jobId = claim.jobId,
                    processingToken = claim.processingToken,
                    errorMessage = errorMessage,
                    nextRetryAt = failedAt.plus(policy.retryDelay),
                    updatedAt = failedAt,
                ),
            )
        }
    }

    private companion object {
        private const val DEFAULT_ERROR_MESSAGE = "나라장터 원문 JSON 처리 중 예상하지 못한 오류가 발생했습니다."
    }
}
