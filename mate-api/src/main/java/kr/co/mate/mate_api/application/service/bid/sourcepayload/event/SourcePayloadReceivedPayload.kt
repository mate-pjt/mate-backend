package kr.co.mate.mate_api.application.service.bid.sourcepayload.event

import kr.co.mate.mate_api.global.event.MateEventPayload
import kr.co.mate.mate_api.global.event.MateEventType

/**
 * 새 source payload가 저장됐음을 알리는 내부 이벤트 payload다.
 *
 * 원본 JSON과 요청 파라미터는 이벤트에 싣지 않고, DB에서 다시 읽을 수 있는 식별자만 전달한다.
 */
data class SourcePayloadReceivedPayload(
    val sourcePayloadId: Long,
) : MateEventPayload {
    override val eventType: MateEventType = MateEventType.SOURCE_PAYLOAD_RECEIVED
}
