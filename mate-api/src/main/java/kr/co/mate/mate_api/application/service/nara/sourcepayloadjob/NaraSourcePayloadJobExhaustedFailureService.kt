package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobExhaustedFailureCommand
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime

/** stale 복구에서 최대 시도를 소진한 Job 하나와 종류별 부가 상태를 원자적으로 실패 확정한다. */
@Service
class NaraSourcePayloadJobExhaustedFailureService(
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val terminalFailureHandlerRegistry: NaraSourcePayloadJobTerminalFailureHandlerRegistry,
    private val writeGuard: NaraSourcePayloadJobWriteGuard,
    private val clock: Clock,
) {
    /**
     * 현재 상위 권한과 실제 소진 후보를 같은 TX에서 검산해 실패를 확정한다.
     * @param command scheduler가 고른 후보/종류/소진 정책이다. 최종 실패 시각은 현재 서버 Clock으로 다시 얻는다.
     * @return 후보가 사라지거나 소진 조건이 달라졌으면 false, 실제 실패 저장이면 true다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 만료·손상 거절은 소진 실패로 바꾸지 않고 전체 rollback한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun fail(command: NaraSourcePayloadJobExhaustedFailureCommand): Boolean {
        val guard = writeGuard.beginExhausted(command.jobId) ?: return false
        val timeout = Duration.between(command.staleStartedBefore, command.now)
        val selectedAt = OffsetDateTime.now(clock)
        val currentCommand = command.copy(now = selectedAt, staleStartedBefore = selectedAt.minus(timeout))
        val candidate =
            processingJobPort.findExhaustedRecoveryCandidateForUpdate(currentCommand)
                ?: return false
        writeGuard.verifyLockedExhausted(guard, candidate)
        // 소진 조건으로 잠긴 실제 후보만 쓰며 잠금 대기 전의 scheduler 시각을 실패 시각으로 저장하지 않는다.
        val failedAt = OffsetDateTime.now(clock)
        val failureCommand = currentCommand.copy(now = failedAt, staleStartedBefore = failedAt.minus(timeout))
        terminalFailureHandlerRegistry.handleIfPresent(
            NaraSourcePayloadJobTerminalFailureContext(
                jobId = candidate.jobId,
                payloadType = candidate.payloadType,
                requestKey = candidate.requestKey,
                collectionRunId = candidate.collectionRunId,
                collectionOperation = candidate.collectionOperation,
                errorCode = RETRY_EXHAUSTED_CODE,
                errorMessage = command.errorMessage,
                failedAt = failedAt,
            ),
        )
        check(processingJobPort.markExhaustedRecoveryCandidateFailed(failureCommand)) {
            "잠근 최대 시도 소진 Job을 최종 실패로 저장할 수 없습니다. jobId=${candidate.jobId}"
        }
        writeGuard.finish(guard)
        return true
    }

    private companion object {
        private const val RETRY_EXHAUSTED_CODE = "STALE_RECOVERY_RETRY_EXHAUSTED"
    }
}
