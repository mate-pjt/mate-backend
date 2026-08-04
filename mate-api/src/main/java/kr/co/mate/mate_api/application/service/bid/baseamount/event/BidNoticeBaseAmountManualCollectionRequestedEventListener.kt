package kr.co.mate.mate_api.application.service.bid.baseamount.event

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionTriggerPort
import kr.co.mate.mate_api.global.config.AsyncConfig
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/** 수동 요청 commit 이후 전용 실행기에서 Airflow DAG를 즉시 제출한다. */
@Component
class BidNoticeBaseAmountManualCollectionRequestedEventListener(
    private val triggerPort: BidNoticeBaseAmountManualCollectionTriggerPort,
) {
    @Async(AsyncConfig.AIRFLOW_TRIGGER_TASK_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun handle(event: MateEvent<BidNoticeBaseAmountManualCollectionRequestedPayload>) {
        try {
            triggerPort.trigger(event.payload.requestId)
        } catch (exception: RuntimeException) {
            AppLog.warn(
                log,
                "BASE_AMOUNT_MANUAL_AIRFLOW_TRIGGER_FAILED",
                "Airflow 수동 수집 DAG 제출에 실패했습니다. PENDING 안전망이 다시 처리합니다. " +
                    "requestId=${event.payload.requestId}",
                exception,
            )
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(BidNoticeBaseAmountManualCollectionRequestedEventListener::class.java)
    }
}
