package kr.co.mate.mate_api.application.service.bid.baseamount.event

import kr.co.mate.mate_api.global.event.MateEventPayload
import kr.co.mate.mate_api.global.event.MateEventType

/** commit 이후 Airflow 수동 수집 DAG를 실행할 요청 ID다. */
data class BidNoticeBaseAmountManualCollectionRequestedPayload(
    val requestId: Long,
) : MateEventPayload {
    override val eventType: MateEventType = MateEventType.BASE_AMOUNT_MANUAL_COLLECTION_REQUESTED
}
