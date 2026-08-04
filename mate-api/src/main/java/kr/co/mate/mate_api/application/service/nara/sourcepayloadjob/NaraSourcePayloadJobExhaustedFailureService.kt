package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobExhaustedFailureCommand
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** stale 복구에서 최대 시도를 소진한 Job 하나와 종류별 부가 상태를 원자적으로 실패 확정한다. */
@Service
class NaraSourcePayloadJobExhaustedFailureService(
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val terminalFailureHandlerRegistry: NaraSourcePayloadJobTerminalFailureHandlerRegistry,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun fail(command: NaraSourcePayloadJobExhaustedFailureCommand): Boolean {
        val candidate =
            processingJobPort.findExhaustedRecoveryCandidateForUpdate(command)
                ?: return false
        terminalFailureHandlerRegistry.handleIfPresent(
            NaraSourcePayloadJobTerminalFailureContext(
                jobId = candidate.jobId,
                payloadType = candidate.payloadType,
                requestKey = candidate.requestKey,
                collectionRunId = candidate.collectionRunId,
                collectionOperation = candidate.collectionOperation,
                errorCode = RETRY_EXHAUSTED_CODE,
                errorMessage = command.errorMessage,
                failedAt = command.now,
            ),
        )
        check(processingJobPort.markExhaustedRecoveryCandidateFailed(command)) {
            "잠근 최대 시도 소진 Job을 최종 실패로 저장할 수 없습니다. jobId=${candidate.jobId}"
        }
        return true
    }

    private companion object {
        private const val RETRY_EXHAUSTED_CODE = "STALE_RECOVERY_RETRY_EXHAUSTED"
    }
}
