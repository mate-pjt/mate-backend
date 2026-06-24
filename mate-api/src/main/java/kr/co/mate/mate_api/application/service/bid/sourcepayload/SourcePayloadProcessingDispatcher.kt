package kr.co.mate.mate_api.application.service.bid.sourcepayload

import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadProcessingUseCase
import kr.co.mate.mate_api.global.config.AsyncConfig
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Service

/**
 * source payload 정규화를 비동기 실행 경계로 넘기는 dispatcher다.
 *
 * listener와 scheduler는 이 dispatcher만 호출하고, 실제 처리 규칙은 processing use case에 위임한다.
 */
@Service
class SourcePayloadProcessingDispatcher(
    private val processingUseCase: SourcePayloadProcessingUseCase,
) {
    @Async(AsyncConfig.SOURCE_PAYLOAD_TASK_EXECUTOR)
    fun dispatch(sourcePayloadId: Long) {
        try {
            processingUseCase.process(sourcePayloadId)
        } catch (exception: RuntimeException) {
            AppLog.error(log, "SOURCE_PAYLOAD_ASYNC_DISPATCH_FAILURE", "source payload 비동기 처리 실패. id=$sourcePayloadId", exception)
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(SourcePayloadProcessingDispatcher::class.java)
    }
}
