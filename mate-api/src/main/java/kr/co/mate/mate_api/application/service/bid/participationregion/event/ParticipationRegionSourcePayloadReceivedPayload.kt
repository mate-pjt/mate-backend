package kr.co.mate.mate_api.application.service.bid.participationregion.event

import kr.co.mate.mate_api.global.event.MateEventPayload
import kr.co.mate.mate_api.global.event.MateEventType

/**
 * 참가가능지역 원문 JSON 저장 데이터가 새로 저장됐음을 알리는 내부 이벤트 payload다.
 *
 * 원문 JSON은 이벤트에 싣지 않고, DB에서 다시 읽을 수 있는 식별자만 전달한다.
 */
data class ParticipationRegionSourcePayloadReceivedPayload(
    val sourcePayloadId: Long,
) : MateEventPayload {
    override val eventType: MateEventType = MateEventType.PARTICIPATION_REGION_SOURCE_PAYLOAD_RECEIVED
}
