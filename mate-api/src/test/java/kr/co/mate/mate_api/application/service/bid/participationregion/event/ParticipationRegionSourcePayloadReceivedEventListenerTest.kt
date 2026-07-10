package kr.co.mate.mate_api.application.service.bid.participationregion.event

import kr.co.mate.mate_api.application.service.bid.participationregion.ParticipationRegionSourcePayloadProcessingDispatcher
import kr.co.mate.mate_api.global.event.MateEvent
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class ParticipationRegionSourcePayloadReceivedEventListenerTest {
    private val clock = Clock.fixed(Instant.parse("2026-07-11T00:00:00Z"), ZoneOffset.UTC)

    @Test
    @DisplayName("참가가능지역 원문 저장 이벤트는 원문 저장 ID를 dispatcher에 전달한다")
    fun handle_receivedEvent_dispatchesSourcePayloadId() {
        val dispatcher = mock(ParticipationRegionSourcePayloadProcessingDispatcher::class.java)
        val listener = ParticipationRegionSourcePayloadReceivedEventListener(dispatcher)

        listener.handle(
            MateEvent.create(
                payload = ParticipationRegionSourcePayloadReceivedPayload(sourcePayloadId = 101L),
                clock = clock,
            ),
        )

        verify(dispatcher).dispatch(101L)
    }
}
