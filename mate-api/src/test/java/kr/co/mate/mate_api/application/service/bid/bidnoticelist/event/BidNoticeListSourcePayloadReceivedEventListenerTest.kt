package kr.co.mate.mate_api.application.service.bid.bidnoticelist.event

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
class BidNoticeListSourcePayloadReceivedEventListenerTest {
    @Autowired
    private lateinit var eventPublisher: ApplicationEventPublisher

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var clock: Clock

    @MockitoBean
    private lateinit var dispatcher: NaraSourcePayloadJobDispatcher

    @DisplayName("source payload received 이벤트는 transaction commit 이후 dispatcher에 전달된다")
    @Test
    fun publishEvent_afterCommit_dispatchesJobId() {
        transactionTemplate.executeWithoutResult {
            eventPublisher.publishEvent(sourcePayloadReceivedEvent(jobId = 101L))
        }

        verify(dispatcher, timeout(1_000)).dispatch(101L)
    }

    @DisplayName("transaction이 rollback되면 dispatcher가 실행되지 않는다")
    @Test
    fun publishEvent_afterRollback_doesNotDispatch() {
        transactionTemplate.executeWithoutResult { status ->
            eventPublisher.publishEvent(sourcePayloadReceivedEvent(jobId = 102L))
            status.setRollbackOnly()
        }

        verify(dispatcher, never()).dispatch(102L)
    }

    @DisplayName("대기열이 가득 차도 commit된 일반 공고 원문 접수 transaction은 실패로 응답하지 않는다")
    @Test
    fun publishEvent_queueFull_doesNotPropagateTaskRejectedException() {
        doThrow(TaskRejectedException("queue full")).`when`(dispatcher).dispatch(103L)

        transactionTemplate.executeWithoutResult {
            eventPublisher.publishEvent(sourcePayloadReceivedEvent(jobId = 103L))
        }

        verify(dispatcher).dispatch(103L)
    }

    private fun sourcePayloadReceivedEvent(jobId: Long): MateEvent<BidNoticeListSourcePayloadReceivedPayload> =
        MateEvent.create(
            payload = BidNoticeListSourcePayloadReceivedPayload(jobId),
            clock = clock,
        )
}
