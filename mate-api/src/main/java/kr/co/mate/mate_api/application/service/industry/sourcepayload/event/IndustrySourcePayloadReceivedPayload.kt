package kr.co.mate.mate_api.application.service.industry.sourcepayload.event

import kr.co.mate.mate_api.global.event.MateEventPayload
import kr.co.mate.mate_api.global.event.MateEventType

/** 새 업종 Job의 작은 ID만 전달한다. Spring은 구체 payload 타입으로 listener를 선택한다. */
data class IndustrySourcePayloadReceivedPayload(
    val jobId: Long,
) : MateEventPayload {
    override val eventType: MateEventType = MateEventType.SOURCE_PAYLOAD_RECEIVED
}
