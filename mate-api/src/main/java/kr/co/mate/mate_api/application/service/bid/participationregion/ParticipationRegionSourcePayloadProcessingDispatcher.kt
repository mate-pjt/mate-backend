package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadProcessingUseCase
import kr.co.mate.mate_api.global.config.AsyncConfig
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Service

/**
 * 참가가능지역 원문 JSON 정규화를 비동기 실행 경계로 넘기는 dispatcher다.
 */
@Service
class ParticipationRegionSourcePayloadProcessingDispatcher(
    private val processingUseCase: BidNoticeParticipationRegionSourcePayloadProcessingUseCase,
) {
    @Async(AsyncConfig.SOURCE_PAYLOAD_TASK_EXECUTOR)
    fun dispatch(sourcePayloadId: Long) {
        try {
            processingUseCase.process(sourcePayloadId)
        } catch (exception: RuntimeException) {
            AppLog.error(log, "PARTICIPATION_REGION_ASYNC_DISPATCH_FAILURE", "참가가능지역 원문 JSON 비동기 처리 실패. id=$sourcePayloadId", exception)
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(ParticipationRegionSourcePayloadProcessingDispatcher::class.java)
    }
}
