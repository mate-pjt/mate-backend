package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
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
    /**
     * 실행기에 제출된 Job을 선점한 worker만 처리하며 저장 권한 거절은 기술 실패로 재분류하지 않는다.
     * @param jobId 실행기에 제출된 실제 원문 job ID다.
     */
    fun process(jobId: Long) {
        val claim =
            try {
                claimService.claim(jobId) ?: return
            } catch (exception: RuntimeException) {
                if (reportWriteRejection(jobId, exception)) return
                throw exception
            }
        val handler = handlerRegistry.get(claim.payloadType)

        try {
            val preparedResult = handler.prepare(claim)
            handler.finalize(claim, preparedResult)
        } catch (exception: NaraSourcePayloadJobPermanentException) {
            recordFailure(claim.jobId, claim, exception, permanent = true)
        } catch (exception: RuntimeException) {
            if (reportWriteRejection(jobId, exception)) return
            recordFailure(claim.jobId, claim, exception, permanent = false)
        }
    }

    /** 처리 오류만 별도 실패 TX에 전달하며 그 TX의 권한 거절도 또 다른 실패 기록으로 재시도하지 않는다. */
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
            if (reportWriteRejection(jobId, recordException)) return
            AppLog.error(
                log,
                "NARA_SOURCE_PAYLOAD_JOB_FAILURE_RECORD_FAILURE",
                "나라장터 원문 JSON 처리 Job 실패 상태를 기록하지 못했습니다. jobId=$jobId",
                recordException,
            )
        }
    }

    /** 만료는 미처리, 연결·TX 손상은 안전한 운영 오류로 구분한다. 어느 쪽도 원천 실패 횟수의 근거가 아니다. */
    private fun reportWriteRejection(
        jobId: Long,
        exception: RuntimeException,
    ): Boolean {
        val code = (exception as? MateException)?.errorCode
        if (code == NaraRangeCollectionErrorCode.WRITE_FENCED) {
            AppLog.info(log, "NARA_SOURCE_PAYLOAD_JOB_WRITE_FENCED", "jobId=$jobId")
            return true
        }
        if (code == NaraRangeCollectionErrorCode.INVALID_HISTORY ||
            code == NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION
        ) {
            AppLog.error(log, "NARA_SOURCE_PAYLOAD_JOB_WRITE_INTEGRITY_FAILURE", "jobId=$jobId, code=${code.code}")
            return true
        }
        return false
    }

    private companion object {
        private val log = LoggerFactory.getLogger(NaraSourcePayloadJobCoordinator::class.java)
    }
}
