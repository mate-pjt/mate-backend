package kr.co.mate.mate_api.application.service.bid.baseamount.event

import kr.co.mate.mate_api.global.event.MateEventPayload
import kr.co.mate.mate_api.global.event.MateEventType

/** commit 이후 공통 dispatcher에 제출할 기초금액 처리 Job ID다. */
data class BidNoticeBaseAmountSourcePayloadReceivedPayload(
    val jobId: Long,
) : MateEventPayload {
    override val eventType: MateEventType = MateEventType.BASE_AMOUNT_SOURCE_PAYLOAD_RECEIVED
}
