package kr.co.mate.mate_api.application.service.bid.baseamount.event

import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.core.task.TaskRejectedException
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/** 기초금액 Job과 원문 저장 commit 이후 공통 worker를 시작한다. */
@Component
class BidNoticeBaseAmountSourcePayloadReceivedEventListener(
    private val dispatcher: NaraSourcePayloadJobDispatcher,
) {
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun handle(event: MateEvent<BidNoticeBaseAmountSourcePayloadReceivedPayload>) {
        try {
            dispatcher.dispatch(event.payload.jobId)
        } catch (exception: TaskRejectedException) {
            AppLog.warn(
                log,
                "BASE_AMOUNT_SOURCE_PAYLOAD_ASYNC_SUBMISSION_REJECTED",
                "기초금액 원문 JSON 비동기 제출이 거부됐습니다. DB recovery가 다시 제출합니다. jobId=${event.payload.jobId}",
                exception,
            )
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(BidNoticeBaseAmountSourcePayloadReceivedEventListener::class.java)
    }
}
