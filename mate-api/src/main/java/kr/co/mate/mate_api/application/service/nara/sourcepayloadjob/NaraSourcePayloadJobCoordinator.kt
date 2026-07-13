package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * Job 선점, 종류별 handler 실행, 실패 상태 기록을 연결하는 공통 worker 진입점이다.
 */
@Service
class NaraSourcePayloadJobCoordinator(
    private val claimService: NaraSourcePayloadJobClaimService,
    private val handlerRegistry: NaraSourcePayloadJobHandlerRegistry,
    private val failureService: NaraSourcePayloadJobFailureService,
) {
    /** 실행기에 제출된 Job을 선점한 worker만 실제 처리한다. */
    fun process(jobId: Long) {
        val claim = claimService.claim(jobId) ?: return
        val handler = handlerRegistry.get(claim.payloadType)

        try {
            val preparedResult = handler.prepare(claim)
            handler.finalize(claim, preparedResult)
        } catch (exception: NaraSourcePayloadJobPermanentException) {
            recordFailure(claim.jobId, claim, exception, permanent = true)
        } catch (exception: RuntimeException) {
            recordFailure(claim.jobId, claim, exception, permanent = false)
        }
    }

    private fun recordFailure(
        jobId: Long,
        claim: NaraSourcePayloadJobClaimResult,
        exception: RuntimeException,
        permanent: Boolean,
    ) {
        AppLog.error(
            log,
            "NARA_SOURCE_PAYLOAD_JOB_PROCESSING_FAILURE",
            "나라장터 원문 JSON 처리 Job 실행에 실패했습니다. jobId=$jobId, permanent=$permanent",
            exception,
        )

        try {
            failureService.recordFailure(claim, exception, permanent)
        } catch (recordException: RuntimeException) {
            AppLog.error(
                log,
                "NARA_SOURCE_PAYLOAD_JOB_FAILURE_RECORD_FAILURE",
                "나라장터 원문 JSON 처리 Job 실패 상태를 기록하지 못했습니다. jobId=$jobId",
                recordException,
            )
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(NaraSourcePayloadJobCoordinator::class.java)
    }
}
