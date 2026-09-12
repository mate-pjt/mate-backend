package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.application.port.input.nara.sourcepayloadjob.NaraSourcePayloadJobRecoveryResult
import kr.co.mate.mate_api.application.port.input.nara.sourcepayloadjob.NaraSourcePayloadJobRecoveryUseCase
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobExhaustedFailureCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobRecoveryCandidateQuery
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/**
 * DB에 남은 나라장터 원문 처리 Job을 종류별 정책에 맞춰 다시 실행기에 제출한다.
 */
@Service
class NaraSourcePayloadJobRecoveryService(
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val policyRegistry: NaraSourcePayloadJobPolicyRegistry,
    private val dispatcher: NaraSourcePayloadJobDispatcher,
    private val exhaustedFailureService: NaraSourcePayloadJobExhaustedFailureService,
    private val clock: Clock,
) : NaraSourcePayloadJobRecoveryUseCase {
    /**
     * 최대 시도 횟수를 사용한 Job을 먼저 실패로 끝내고, 아직 시도가 남은 복구 후보만 다시 제출한다.
     *
     * PROCESSING Job은 종류별 timeout을 넘긴 경우에만 두 조회의 대상이 된다.
     */
    override fun recover(): NaraSourcePayloadJobRecoveryResult {
        val now = OffsetDateTime.now(clock)
        var candidateCount = 0
        var submittedCount = 0
        var submissionFailedCount = 0
        var exhaustedFailedCount = 0

        policyRegistry.supportedPayloadTypes.forEach { payloadType ->
            val policy = policyRegistry.get(payloadType)
            val staleStartedBefore = now.minus(policy.processingTimeout)
            val exhaustedCandidates =
                processingJobPort.findExhaustedRecoveryCandidateIds(
                    NaraSourcePayloadJobRecoveryCandidateQuery(
                        payloadType = payloadType,
                        now = now,
                        staleStartedBefore = staleStartedBefore,
                        maxProcessingAttempts = policy.maxProcessingAttempts,
                        limit = policy.recoveryBatchSize,
                    ),
                )
            exhaustedCandidates.forEach { jobId ->
                val command =
                    NaraSourcePayloadJobExhaustedFailureCommand(
                        jobId = jobId,
                        payloadType = payloadType,
                        now = now,
                        staleStartedBefore = staleStartedBefore,
                        maxProcessingAttempts = policy.maxProcessingAttempts,
                        errorMessage = "최대 처리 횟수를 모두 사용해 자동 복구를 종료했습니다.",
                    )
                try {
                    if (exhaustedFailureService.fail(command)) {
                        exhaustedFailedCount += 1
                    }
                } catch (exception: RuntimeException) {
                    if ((exception as? MateException)?.errorCode == NaraRangeCollectionErrorCode.WRITE_FENCED) {
                        AppLog.info(log, "NARA_SOURCE_PAYLOAD_JOB_EXHAUSTED_WRITE_FENCED", "jobId=$jobId")
                    } else {
                        AppLog.error(
                            log,
                            "NARA_SOURCE_PAYLOAD_JOB_EXHAUSTED_FAILURE",
                            "최대 시도 소진 Job의 최종 실패 확정에 실패했습니다. jobId=$jobId",
                            exception,
                        )
                    }
                }
            }

            val candidates =
                processingJobPort.findRecoveryCandidateIds(
                    NaraSourcePayloadJobRecoveryCandidateQuery(
                        payloadType = payloadType,
                        now = now,
                        staleStartedBefore = staleStartedBefore,
                        maxProcessingAttempts = policy.maxProcessingAttempts,
                        limit = policy.recoveryBatchSize,
                    ),
                )
            candidateCount += candidates.size

            candidates.forEach { jobId ->
                try {
                    dispatcher.dispatch(jobId)
                    submittedCount += 1
                } catch (exception: RuntimeException) {
                    submissionFailedCount += 1
                    AppLog.error(
                        log,
                        "NARA_SOURCE_PAYLOAD_JOB_RECOVERY_SUBMISSION_FAILURE",
                        "나라장터 원문 처리 Job 복구 제출에 실패했습니다. jobId=$jobId",
                        exception,
                    )
                }
            }
        }

        return NaraSourcePayloadJobRecoveryResult(
            candidateCount = candidateCount,
            submittedCount = submittedCount,
            submissionFailedCount = submissionFailedCount,
            exhaustedFailedCount = exhaustedFailedCount,
        )
    }

    private companion object {
        private val log = LoggerFactory.getLogger(NaraSourcePayloadJobRecoveryService::class.java)
    }
}
