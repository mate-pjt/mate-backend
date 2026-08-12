package kr.co.mate.mate_api.application.service.bid.bidresult.event

import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.event.MateEventPayload
import kr.co.mate.mate_api.global.event.MateEventType
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.core.task.TaskRejectedException
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/** commit 이후 공통 dispatcher에 제출할 BID_RESULT Job ID다. */
data class BidNoticeResultSourcePayloadReceivedPayload(
    val jobId: Long,
) : MateEventPayload {
    override val eventType = MateEventType.BID_RESULT_SOURCE_PAYLOAD_RECEIVED
}

/** BID_RESULT Job과 raw 원문 commit 이후 기존 공통 worker를 시작한다. */
@Component
class BidNoticeResultSourcePayloadReceivedEventListener(
    private val dispatcher: NaraSourcePayloadJobDispatcher,
) {
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun handle(event: MateEvent<BidNoticeResultSourcePayloadReceivedPayload>) {
        try {
            dispatcher.dispatch(event.payload.jobId)
        } catch (exception: TaskRejectedException) {
            AppLog.warn(
                log,
                "BID_RESULT_ASYNC_SUBMISSION_REJECTED",
                "BID_RESULT 원문 비동기 제출이 거부됐습니다. DB recovery가 재제출합니다. jobId=${event.payload.jobId}",
                exception,
            )
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(BidNoticeResultSourcePayloadReceivedEventListener::class.java)
    }
}
