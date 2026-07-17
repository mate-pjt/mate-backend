package kr.co.mate.mate_api.application.service.bid.licenselimit.event

import kr.co.mate.mate_api.global.event.MateEventPayload
import kr.co.mate.mate_api.global.event.MateEventType

/** commit 이후 공통 실행기에 제출할 면허제한 처리 Job ID다. */
data class BidNoticeLicenseLimitSourcePayloadReceivedPayload(
    val jobId: Long,
) : MateEventPayload {
    override val eventType: MateEventType = MateEventType.LICENSE_LIMIT_SOURCE_PAYLOAD_RECEIVED
}
