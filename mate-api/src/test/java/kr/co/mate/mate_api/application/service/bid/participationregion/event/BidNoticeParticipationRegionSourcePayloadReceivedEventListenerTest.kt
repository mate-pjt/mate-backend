package kr.co.mate.mate_api.application.service.bid.participationregion.event

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.global.event.MateEvent
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.never
import org.mockito.Mockito.timeout
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.annotation.Import
import org.springframework.core.task.TaskRejectedException
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

@SpringBootTest
@ActiveProfiles("local")
@Import(TestcontainersConfiguration::class)
class BidNoticeParticipationRegionSourcePayloadReceivedEventListenerTest {
    @Autowired
    private lateinit var eventPublisher: ApplicationEventPublisher

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var clock: Clock

    @MockitoBean
    private lateinit var dispatcher: NaraSourcePayloadJobDispatcher

    @Test
    @DisplayName("참가가능지역 원문 접수 이벤트는 transaction commit 이후 dispatcher에 전달된다")
    fun publishEvent_afterCommit_dispatchesJobId() {
        transactionTemplate.executeWithoutResult {
            eventPublisher.publishEvent(receivedEvent(jobId = 101L))
        }

        verify(dispatcher, timeout(1_000)).dispatch(101L)
    }

    @Test
    @DisplayName("참가가능지역 원문 접수 transaction이 rollback되면 dispatcher가 실행되지 않는다")
    fun publishEvent_afterRollback_doesNotDispatch() {
        transactionTemplate.executeWithoutResult { status ->
            eventPublisher.publishEvent(receivedEvent(jobId = 102L))
            status.setRollbackOnly()
        }

        verify(dispatcher, never()).dispatch(102L)
    }

    @Test
    @DisplayName("대기열이 가득 차도 commit 이후 참가가능지역 원문 접수 흐름은 실패하지 않는다")
    fun publishEvent_queueFull_doesNotPropagateTaskRejectedException() {
        doThrow(TaskRejectedException("queue full")).`when`(dispatcher).dispatch(103L)

        transactionTemplate.executeWithoutResult {
            eventPublisher.publishEvent(receivedEvent(jobId = 103L))
        }

        verify(dispatcher).dispatch(103L)
    }

    private fun receivedEvent(jobId: Long): MateEvent<BidNoticeParticipationRegionSourcePayloadReceivedPayload> =
        MateEvent.create(
            payload = BidNoticeParticipationRegionSourcePayloadReceivedPayload(jobId),
            clock = clock,
        )
}
