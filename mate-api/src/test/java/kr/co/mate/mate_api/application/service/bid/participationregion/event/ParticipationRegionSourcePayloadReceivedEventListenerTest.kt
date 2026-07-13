package kr.co.mate.mate_api.application.service.bid.participationregion.event

import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.global.event.MateEvent
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.springframework.core.task.TaskRejectedException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class ParticipationRegionSourcePayloadReceivedEventListenerTest {
    private val clock = Clock.fixed(Instant.parse("2026-07-11T00:00:00Z"), ZoneOffset.UTC)

    @Test
    @DisplayName("참가가능지역 원문 저장 이벤트는 공통 Job ID를 dispatcher에 전달한다")
    fun handle_receivedEvent_dispatchesJobId() {
        val dispatcher = mock(NaraSourcePayloadJobDispatcher::class.java)
        val listener = ParticipationRegionSourcePayloadReceivedEventListener(dispatcher)

        listener.handle(
            MateEvent.create(
                payload = ParticipationRegionSourcePayloadReceivedPayload(jobId = 101L),
                clock = clock,
            ),
        )

        verify(dispatcher).dispatch(101L)
    }

    @Test
    @DisplayName("대기열이 가득 차도 commit 이후 참가가능지역 원문 접수 흐름은 실패하지 않는다")
    fun handle_queueFull_swallowsTaskRejectedException() {
        val dispatcher = mock(NaraSourcePayloadJobDispatcher::class.java)
        val listener = ParticipationRegionSourcePayloadReceivedEventListener(dispatcher)
        doThrow(TaskRejectedException("queue full")).`when`(dispatcher).dispatch(102L)

        listener.handle(
            MateEvent.create(
                payload = ParticipationRegionSourcePayloadReceivedPayload(jobId = 102L),
                clock = clock,
            ),
        )

        verify(dispatcher).dispatch(102L)
    }
}
