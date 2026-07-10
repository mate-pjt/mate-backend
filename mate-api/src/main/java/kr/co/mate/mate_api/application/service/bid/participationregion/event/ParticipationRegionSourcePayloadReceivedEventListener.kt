package kr.co.mate.mate_api.application.service.bid.participationregion.event

import kr.co.mate.mate_api.application.service.bid.participationregion.ParticipationRegionSourcePayloadProcessingDispatcher
import kr.co.mate.mate_api.global.event.MateEvent
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/**
 * 참가가능지역 원문 JSON 저장 transaction이 commit된 뒤 정규화 작업을 시작한다.
 */
@Component
class ParticipationRegionSourcePayloadReceivedEventListener(
    private val dispatcher: ParticipationRegionSourcePayloadProcessingDispatcher,
) {
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun handle(event: MateEvent<ParticipationRegionSourcePayloadReceivedPayload>) {
        dispatcher.dispatch(event.payload.sourcePayloadId)
    }
}
