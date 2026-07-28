package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.adapter.input.scheduler.bid.BidNoticeAValueComponentReprocessScheduler
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReprocessResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReprocessUseCase
import kr.co.mate.mate_api.application.service.bid.baseamount.event.BidNoticeBaseAmountSourcePayloadReceivedEventListener
import kr.co.mate.mate_api.application.service.bid.baseamount.event.BidNoticeBaseAmountSourcePayloadReceivedPayload
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.global.event.MateEvent
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.springframework.core.task.TaskRejectedException
import java.time.Clock

class BidNoticeBaseAmountAsyncBoundaryTest {
    @DisplayName("원문 commit 이벤트는 Job ID를 dispatcher에 제출한다")
    @Test
    fun eventListener_receivedEvent_dispatchesJob() {
        val dispatcher = mock(NaraSourcePayloadJobDispatcher::class.java)
        val listener = BidNoticeBaseAmountSourcePayloadReceivedEventListener(dispatcher)

        listener.handle(event(41L))

        verify(dispatcher).dispatch(41L)
    }

    @DisplayName("비동기 대기열 거부는 접수 결과를 되돌리지 않고 recovery에 맡긴다")
    @Test
    fun eventListener_taskRejected_swallowsForDatabaseRecovery() {
        val dispatcher = mock(NaraSourcePayloadJobDispatcher::class.java)
        doThrow(TaskRejectedException("full")).`when`(dispatcher).dispatch(41L)
        val listener = BidNoticeBaseAmountSourcePayloadReceivedEventListener(dispatcher)

        assertThatCode { listener.handle(event(41L)) }.doesNotThrowAnyException()
    }

    @DisplayName("재처리 scheduler는 대상 유무와 무관하게 한 번만 조회한다")
    @Test
    fun scheduler_normalResult_callsProcessNextOnce() {
        listOf(false, true).forEach { result ->
            val useCase = RecordingReprocessUseCase(result = result)
            BidNoticeAValueComponentReprocessScheduler(useCase).reprocess()
            assertThat(useCase.calls).isEqualTo(1)
        }
    }

    @DisplayName("재처리 scheduler는 한 batch 예외를 외부로 전파하지 않는다")
    @Test
    fun scheduler_runtimeFailure_swallowsAndReturnsNextSchedule() {
        val useCase = RecordingReprocessUseCase(exception = IllegalStateException("broken"))

        assertThatCode { BidNoticeAValueComponentReprocessScheduler(useCase).reprocess() }
            .doesNotThrowAnyException()
    }

    private fun event(jobId: Long): MateEvent<BidNoticeBaseAmountSourcePayloadReceivedPayload> =
        MateEvent.create(
            BidNoticeBaseAmountSourcePayloadReceivedPayload(jobId),
            Clock.systemUTC(),
        )

    private class RecordingReprocessUseCase(
        private val result: Boolean = false,
        private val exception: RuntimeException? = null,
    ) : BidNoticeAValueComponentReprocessUseCase {
        var calls = 0

        override fun processNext(): Boolean {
            calls += 1
            exception?.let { throw it }
            return result
        }

        override fun retry(requestId: Long): BidNoticeAValueComponentReprocessResult = error("scheduler 테스트에서는 retry를 호출하지 않습니다.")
    }
}
