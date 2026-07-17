package kr.co.mate.mate_api.application.service.bid.bidnoticelist.event

import kr.co.mate.mate_api.global.event.MateEventPayload
import kr.co.mate.mate_api.global.event.MateEventType

/**
 * 새 공고 목록 원문 처리 Job이 원문 JSON과 함께 저장됐음을 알리는 내부 이벤트 payload다.
 *
 * 원문 JSON과 요청 파라미터는 이벤트에 싣지 않고, 공통 worker가 조회할 Job ID만 전달한다.
 */
data class BidNoticeListSourcePayloadReceivedPayload(
    val jobId: Long,
) : MateEventPayload {
    override val eventType: MateEventType = MateEventType.SOURCE_PAYLOAD_RECEIVED
}
