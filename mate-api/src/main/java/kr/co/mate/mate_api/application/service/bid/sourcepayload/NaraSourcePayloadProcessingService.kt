package kr.co.mate.mate_api.application.service.bid.sourcepayload

import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadProcessResult
import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadProcessingUseCase
import kr.co.mate.mate_api.application.service.bid.sourcepayload.parser.NaraBidNoticePayloadParser
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

@Service
class NaraSourcePayloadProcessingService(
    private val claimService: SourcePayloadClaimService,
    private val parser: NaraBidNoticePayloadParser,
    private val pageWriter: SourcePayloadPageWriter,
    private val failureRecorder: SourcePayloadFailureRecorder,
) : SourcePayloadProcessingUseCase {
    /**
     * source payload 한 건을 정규화한다.
     *
     * 이 메서드 전체에는 transaction을 걸지 않는다. claim, 완료 쓰기, 실패 기록이 각각 필요한 만큼만
     * 짧은 transaction을 가진다.
     */
    override fun process(sourcePayloadId: Long): SourcePayloadProcessResult {
        val claim = claimService.claim(sourcePayloadId) ?: return SourcePayloadProcessResult.skipped(sourcePayloadId)
        val parseResult = parser.parse(claim.payloadJson)

        parseResult.batchFailure?.let { failure ->
            AppLog.warn(log, "SOURCE_PAYLOAD_BATCH_FAILURE", failure.errorMessage)
            return failureRecorder.markBatchFailure(claim, failure)
        }

        return try {
            pageWriter.write(claim, parseResult)
        } catch (exception: RuntimeException) {
            AppLog.error(log, "SOURCE_PAYLOAD_PROCESSING_FAILURE", "source payload processing failed. id=$sourcePayloadId", exception)
            failureRecorder.recordSystemFailure(claim, exception)
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(NaraSourcePayloadProcessingService::class.java)
    }
}
