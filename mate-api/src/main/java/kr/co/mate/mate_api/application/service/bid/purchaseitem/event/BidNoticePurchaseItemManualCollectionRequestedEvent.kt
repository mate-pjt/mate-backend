package kr.co.mate.mate_api.application.service.bid.purchaseitem.event

import kr.co.mate.mate_api.application.service.bid.purchaseitem.BidNoticePurchaseItemManualTriggerCoordinator
import kr.co.mate.mate_api.global.config.AsyncConfig
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.event.MateEventPayload
import kr.co.mate.mate_api.global.event.MateEventType
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

data class BidNoticePurchaseItemManualCollectionRequestedPayload(
    val requestId: Long,
) : MateEventPayload {
    override val eventType = MateEventType.PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTED
}

/** 요청 commit 이후 purchase-item 전용 Airflow DAG를 제출한다. */
@Component
class BidNoticePurchaseItemManualCollectionRequestedEventListener(
    private val coordinator: BidNoticePurchaseItemManualTriggerCoordinator,
) {
    @Async(AsyncConfig.AIRFLOW_TRIGGER_TASK_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun handle(event: MateEvent<BidNoticePurchaseItemManualCollectionRequestedPayload>) {
        try {
            coordinator.submit(event.payload.requestId)
        } catch (exception: RuntimeException) {
            AppLog.warn(
                log,
                "PURCHASE_ITEM_MANUAL_AIRFLOW_TRIGGER_FAILED",
                "Airflow 구매품목 수동 DAG 제출에 실패했습니다. PENDING recovery가 다시 처리합니다. requestId=${event.payload.requestId}",
                exception,
            )
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(BidNoticePurchaseItemManualCollectionRequestedEventListener::class.java)
    }
}
