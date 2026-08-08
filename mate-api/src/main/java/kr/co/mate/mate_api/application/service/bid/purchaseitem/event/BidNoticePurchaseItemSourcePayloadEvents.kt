package kr.co.mate.mate_api.application.service.bid.purchaseitem.event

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

/** commit 이후 공통 dispatcher에 제출할 구매품목 Job ID다. */
data class BidNoticePurchaseItemSourcePayloadReceivedPayload(
    val jobId: Long,
) : MateEventPayload {
    override val eventType: MateEventType = MateEventType.PURCHASE_ITEM_SOURCE_PAYLOAD_RECEIVED
}

/** 구매품목 원문과 Job 저장 commit 이후 worker를 시작한다. */
@Component
class BidNoticePurchaseItemSourcePayloadReceivedEventListener(
    private val dispatcher: NaraSourcePayloadJobDispatcher,
) {
    private val log = LoggerFactory.getLogger(BidNoticePurchaseItemSourcePayloadReceivedEventListener::class.java)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun handle(event: MateEvent<BidNoticePurchaseItemSourcePayloadReceivedPayload>) {
        try {
            dispatcher.dispatch(event.payload.jobId)
        } catch (exception: TaskRejectedException) {
            AppLog.warn(
                log,
                "PURCHASE_ITEM_ASYNC_SUBMISSION_REJECTED",
                "구매품목 원문 비동기 제출이 거부됐습니다. DB recovery가 재제출합니다. jobId=${event.payload.jobId}",
                exception,
            )
        }
    }
}
