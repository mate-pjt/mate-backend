package kr.co.mate.mate_api.application.service.bid.sourcepayload

import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadRecoveryResult
import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadRecoveryUseCase
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.SourcePayloadProcessingPort
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadRecoveryCandidateQuery
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

@Service
class SourcePayloadRecoveryService(
    private val sourcePayloadProcessingPort: SourcePayloadProcessingPort,
    private val dispatcher: SourcePayloadProcessingDispatcher,
    private val properties: SourcePayloadProperties,
    private val clock: Clock,
) : SourcePayloadRecoveryUseCase {
    /**
     * DB 상태를 기준으로 유실된 처리 신호를 다시 제출한다.
     *
     * 이 메서드는 긴 transaction을 만들지 않는다. 후보 조회는 snapshot이고, 최종 중복 방지는 processing claim이 담당한다.
     */
    override fun recover(): SourcePayloadRecoveryResult {
        val now = OffsetDateTime.now(clock)
        val candidates =
            sourcePayloadProcessingPort.findRecoveryCandidateIds(
                SourcePayloadRecoveryCandidateQuery(
                    now = now,
                    staleStartedBefore = now.minus(properties.processingTimeout),
                    limit = properties.recoveryBatchSize,
                ),
            )

        var submittedCount = 0
        var submissionFailedCount = 0

        candidates.forEach { sourcePayloadId ->
            try {
                dispatcher.dispatch(sourcePayloadId)
                submittedCount += 1
            } catch (exception: RuntimeException) {
                submissionFailedCount += 1
                AppLog.error(
                    log,
                    "SOURCE_PAYLOAD_RECOVERY_SUBMISSION_FAILURE",
                    "source payload recovery 제출 실패. id=$sourcePayloadId",
                    exception,
                )
            }
        }

        return SourcePayloadRecoveryResult(
            candidateCount = candidates.size,
            submittedCount = submittedCount,
            submissionFailedCount = submissionFailedCount,
        )
    }

    private companion object {
        private val log = LoggerFactory.getLogger(SourcePayloadRecoveryService::class.java)
    }
}
